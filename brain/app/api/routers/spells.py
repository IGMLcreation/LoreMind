"""Catalogue de sorts : relevé des sorts décrits dans un morceau de règles."""
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

from app.api.deps import get_llm_provider
from app.application.llm_json import load_json_object
from app.application.llm_retry import generate_with_retry
from app.application.prompts import spell_extraction as spell_prompts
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
                "properties": {
                    "name": {"type": "string"},
                    "level": {"type": "string"},
                    "school": {"type": "string"},
                    "description": {"type": "string"},
                    "values": {"type": "object"},
                    "excerpt": {"type": "string"},
                },
                "required": ["name", "description", "excerpt"],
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
    """Un sort relevé. `excerpt` : passage du texte, que le Core vérifie mot pour mot."""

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

    Le Core vérifie ensuite, pour chaque sort, que son nom et le passage cité se retrouvent
    dans le texte envoyé ; une liste vide signifie que le morceau ne décrit aucun sort.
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
    return SpellExtractionResponseDTO(spells=_clean_spells(parsed.get("spells")))


def _text(value: object) -> str:
    """Texte d'une valeur renvoyée par le modèle (un nombre arrive parfois en nombre)."""
    if isinstance(value, bool) or value is None:
        return ""
    if isinstance(value, (str, int, float)):
        return str(value).strip()
    return ""


def _clean_spells(raw: object) -> list[ExtractedSpellDTO]:
    """Garde les sorts complets (nom, description et passage cité non vides).

    La vérification du nom et du passage contre les règles est faite par le Core.
    """
    out: list[ExtractedSpellDTO] = []
    if not isinstance(raw, list):
        return out
    for entry in raw:
        if not isinstance(entry, dict):
            continue
        name, description, excerpt = (_text(entry.get(key)) for key in ("name", "description", "excerpt"))
        if not name or not description or not excerpt:
            continue
        values = entry.get("values")
        out.append(ExtractedSpellDTO(
            name=name,
            level=_text(entry.get("level")),
            school=_text(entry.get("school")),
            description=description,
            values={str(k).strip(): _text(v) for k, v in values.items() if str(k).strip() and _text(v)}
            if isinstance(values, dict) else {},
            excerpt=excerpt,
        ))
    return out
