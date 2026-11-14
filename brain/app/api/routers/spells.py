"""Catalogue de sorts : relevé des sorts décrits dans un morceau de règles."""
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

from app.api.deps import get_llm_provider
from app.application.llm_json import load_json_object
from app.application.llm_retry import generate_with_retry
from app.application.prompts import spell_extraction as spell_prompts
from app.application.spell_location import locate_spells
from app.domain.ports import LLMProvider, LLMProviderError

router = APIRouter()

# Schéma de sortie : passé tel quel aux modèles locaux (sortie structurée), traduit en mode
# JSON par les fournisseurs cloud.
_SPELLS_SCHEMA: dict = {
    "type": "object",
    "properties": {
        "spells": {
            "type": "array",
            "items": {
                "type": "object",
                # Pas de description : le modèle désigne le sort, le code reprend son texte
                # dans les règles (cf. spell_location).
                "properties": {
                    "name": {"type": "string"},
                    "level": {"type": "string"},
                    "school": {"type": "string"},
                    "values": {"type": "object"},
                    "start": {"type": "string"},
                },
                "required": ["name", "start"],
            },
        },
    },
    "required": ["spells"],
}


class SpellFieldDTO(BaseModel):
    """Un champ du modèle de sort du système. `type` : `TEXT` ou `NUMBER`."""

    name: str = Field(default="")
    type: str = Field(default="TEXT")


class SpellExtractionRequestDTO(BaseModel):
    """Un morceau de règles (borné par le Core) et les champs à remplir pour chaque sort."""

    system_name: str = Field(default="")
    section_title: str = Field(default="")
    text: str = Field(default="")
    fields: list[SpellFieldDTO] = Field(default_factory=list)
    avoid: list[str] = Field(default_factory=list)


class ExtractedSpellDTO(BaseModel):
    """Un sort relevé. `description` : tranche du texte des règles, reprise telle quelle.
    `excerpt` : son début, que le Core retrouve mot pour mot dans le texte envoyé."""

    name: str
    level: str = ""
    school: str = ""
    description: str
    values: dict[str, str] = Field(default_factory=dict)
    excerpt: str


class SpellExtractionResponseDTO(BaseModel):
    spells: list[ExtractedSpellDTO]


@router.post("/generate/spell-extraction", response_model=SpellExtractionResponseDTO)
async def generate_spell_extraction(
    body: SpellExtractionRequestDTO,
    llm: Annotated[LLMProvider, Depends(get_llm_provider)],
) -> SpellExtractionResponseDTO:
    """Relève les sorts décrits dans un morceau de règles. Rien n'est enregistré.

    Le modèle désigne les sorts (nom, niveau, école, valeurs, premiers mots du bloc) ; la
    description de chacun est la tranche du texte qui suit son nom, reprise telle quelle. Le
    Core vérifie ensuite que le nom et le début de la description se retrouvent dans le texte
    envoyé ; une liste vide signifie que le morceau ne décrit aucun sort.
    """
    if not body.text.strip():
        raise HTTPException(status_code=422, detail="Aucun texte de règles fourni.")
    prompt = spell_prompts.spell_extraction_prompt(
        body.system_name, body.section_title, body.text,
        [f.model_dump() for f in body.fields], body.avoid)
    try:
        # Température basse : on relève ce qui est écrit, on n'écrit rien.
        raw = await generate_with_retry(llm, prompt, output_format=_SPELLS_SCHEMA, temperature=0.1)
    except LLMProviderError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc

    parsed, _ = load_json_object(raw)
    if not isinstance(parsed, dict):
        raise HTTPException(status_code=502, detail="Le modèle n'a pas renvoyé de liste de sorts exploitable.")
    return SpellExtractionResponseDTO(spells=[
        ExtractedSpellDTO(name=spell.name, level=spell.level, school=spell.school,
                          description=spell.description, values=spell.values, excerpt=spell.excerpt)
        for spell in locate_spells(parsed.get("spells"), body.text, body.section_title)
    ])
