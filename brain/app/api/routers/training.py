"""Entraînement aux règles : série de situations à trancher, comparaison d'une réponse."""
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

from app.api.deps import get_llm_provider
from app.application.llm_json import load_json_object
from app.application.llm_retry import generate_with_retry
from app.application.prompts import rule_training as rule_training_prompts
from app.core.language import get_user_language
from app.domain.ports import LLMProvider, LLMProviderError

router = APIRouter()

# Schémas de sortie : passés tels quels aux modèles locaux (sortie structurée), traduits en
# mode JSON par les fournisseurs cloud.
_DRILLS_SCHEMA: dict = {
    "type": "object",
    "properties": {
        "drills": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "scene": {"type": "integer"},
                    "situation": {"type": "string"},
                    "section": {"type": "string"},
                    "excerpt": {"type": "string"},
                    "ruling": {"type": "string"},
                },
                "required": ["situation", "section", "excerpt", "ruling"],
            },
        },
    },
    "required": ["drills"],
}

_REVIEW_SCHEMA: dict = {
    "type": "object",
    "properties": {
        "verdict": {"type": "string", "enum": list(rule_training_prompts.VERDICTS)},
        "feedback": {"type": "string"},
    },
    "required": ["verdict", "feedback"],
}


class DrillSceneDTO(BaseModel):
    """Une scène du scénario, résumée par le Core : le décor d'une situation."""

    name: str = Field(default="")
    kind: str = Field(default="")
    text: str = Field(default="")


class RuleDrillsRequestDTO(BaseModel):
    """Sections de règles utiles (choisies et bornées par le Core) + scènes du scénario."""

    system_name: str = Field(default="")
    sections: dict[str, str] = Field(default_factory=dict)
    scenes: list[DrillSceneDTO] = Field(default_factory=list)
    count: int = Field(default=5, ge=1, le=10)
    avoid: list[str] = Field(default_factory=list)


class RuleDrillDTO(BaseModel):
    """Une situation et son corrigé. `scene` : numéro de la scène (à partir de 1), 0 si aucune."""

    scene: int = 0
    situation: str
    section: str
    excerpt: str
    ruling: str


class RuleDrillsResponseDTO(BaseModel):
    drills: list[RuleDrillDTO]


@router.post("/generate/rule-drills", response_model=RuleDrillsResponseDTO)
async def generate_rule_drills(
    body: RuleDrillsRequestDTO,
    llm: Annotated[LLMProvider, Depends(get_llm_provider)],
    language: Annotated[str, Depends(get_user_language)],
) -> RuleDrillsResponseDTO:
    """Prépare une série de situations à trancher, corrigé compris, en un seul appel.

    Rien n'est enregistré. Le Core vérifie ensuite chaque extrait cité contre les règles
    envoyées ; une liste vide signifie que les extraits ne contiennent aucune règle de table.
    """
    sections = {t: c for t, c in body.sections.items() if t.strip() and c.strip()}
    if not sections:
        raise HTTPException(status_code=422, detail="Aucune règle fournie pour préparer une série.")
    prompt = rule_training_prompts.rule_drills_prompt(
        body.system_name, sections, [s.model_dump() for s in body.scenes],
        body.count, body.avoid, language)
    try:
        # Température moyenne : des situations variées, mais un extrait recopié fidèlement.
        raw = await generate_with_retry(llm, prompt, output_format=_DRILLS_SCHEMA, temperature=0.5)
    except LLMProviderError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc

    parsed, _ = load_json_object(raw)
    if not isinstance(parsed, dict):
        raise HTTPException(status_code=502, detail="Le modèle n'a pas renvoyé de série exploitable.")
    return RuleDrillsResponseDTO(drills=_clean_drills(parsed.get("drills")))


def _clean_drills(raw: object) -> list[RuleDrillDTO]:
    """Garde les situations complètes (quatre textes non vides) ; numéro de scène ramené à un entier.

    La vérification de l'extrait contre les règles est faite par le Core.
    """
    out: list[RuleDrillDTO] = []
    if not isinstance(raw, list):
        return out
    for entry in raw:
        if not isinstance(entry, dict):
            continue
        texts = [entry.get(key) for key in ("situation", "section", "excerpt", "ruling")]
        if not all(isinstance(t, str) and t.strip() for t in texts):
            continue
        scene = entry.get("scene")
        if isinstance(scene, str) and scene.strip().isdigit():
            scene = int(scene.strip())
        out.append(RuleDrillDTO(
            scene=scene if isinstance(scene, int) and not isinstance(scene, bool) and scene > 0 else 0,
            situation=texts[0].strip(),
            section=texts[1].strip(),
            excerpt=texts[2].strip(),
            ruling=texts[3].strip(),
        ))
    return out


class RuleDrillReviewRequestDTO(BaseModel):
    """La décision du MJ face au corrigé d'une situation."""

    system_name: str = Field(default="")
    section_title: str = Field(default="")
    section_text: str = Field(default="")
    situation: str = Field(default="")
    excerpt: str = Field(default="")
    ruling: str = Field(default="")
    answer: str = Field(default="")


class RuleDrillReviewResponseDTO(BaseModel):
    """`verdict` : `right`, `partial` ou `off`."""

    verdict: str
    feedback: str


@router.post("/generate/rule-drill-review", response_model=RuleDrillReviewResponseDTO)
async def generate_rule_drill_review(
    body: RuleDrillReviewRequestDTO,
    llm: Annotated[LLMProvider, Depends(get_llm_provider)],
    language: Annotated[str, Depends(get_user_language)],
) -> RuleDrillReviewResponseDTO:
    """Compare la décision écrite par le MJ aux règles et au corrigé de la situation."""
    if not body.answer.strip() or not body.situation.strip() or not body.section_text.strip():
        raise HTTPException(status_code=422, detail="Situation, règles et réponse sont nécessaires.")
    prompt = rule_training_prompts.rule_drill_review_prompt(
        body.system_name, body.section_title, body.section_text, body.situation,
        body.excerpt, body.ruling, body.answer, language)
    try:
        raw = await generate_with_retry(llm, prompt, output_format=_REVIEW_SCHEMA, temperature=0.2)
    except LLMProviderError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc

    parsed, _ = load_json_object(raw)
    verdict = parsed.get("verdict") if isinstance(parsed, dict) else None
    feedback = parsed.get("feedback") if isinstance(parsed, dict) else None
    if (not isinstance(verdict, str) or verdict.strip().lower() not in rule_training_prompts.VERDICTS
            or not isinstance(feedback, str) or not feedback.strip()):
        raise HTTPException(status_code=502, detail="Le modèle n'a pas renvoyé de comparaison exploitable.")
    return RuleDrillReviewResponseDTO(verdict=verdict.strip().lower(), feedback=feedback.strip())
