"""Entraînement aux règles : prompts, nettoyage et routes (série, comparaison)."""
from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from app.api.deps import get_llm_provider
from app.api.routers.training import _clean_drills
from app.application.prompts.rule_training import rule_drill_review_prompt, rule_drills_prompt
from app.main import app

_SECRET = "secret-de-test"
_SECTIONS = {"Combat": "Une attaque réussit si le jet dépasse la Garde.", "Repos": "Une nuit rend tous les PV."}
_SCENES = [{"name": "La crypte", "kind": "ENCOUNTER", "text": "Deux gardes devant une statue."}]


class FakeLLM:
    def __init__(self, response: str) -> None:
        self.response = response
        self.prompt: str | None = None
        self.output_format: object = None
        self.temperature: float | None = None

    async def generate(self, prompt: str, *, output_format=None, temperature=None) -> str:
        self.prompt = prompt
        self.output_format = output_format
        self.temperature = temperature
        return self.response


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setenv("INTERNAL_SHARED_SECRET", _SECRET)
    with TestClient(app) as test_client:
        test_client.headers["X-Internal-Secret"] = _SECRET
        yield test_client
    app.dependency_overrides.clear()


def test_drills_prompt_carries_rules_scenes_count_avoided_and_language():
    prompt = rule_drills_prompt(
        "Brumes", {**_SECTIONS, "Vide": "  "}, _SCENES, 4, ["Un joueur saute le ravin.", " "], "en")

    assert "« Brumes »" in prompt
    assert "Écris 4 situations" in prompt
    assert "### Combat\nUne attaque réussit si le jet dépasse la Garde." in prompt
    assert "### Vide" not in prompt, "une section sans contenu n'est pas envoyée"
    assert "[1] La crypte (ENCOUNTER)\nDeux gardes devant une statue." in prompt
    assert "- Un joueur saute le ravin." in prompt
    assert "MOT POUR MOT" in prompt
    assert "Ne lance AUCUN dé" in prompt
    assert '{"drills": []}' in prompt
    assert "anglais" in prompt


def test_drills_prompt_without_scene_or_avoided_situation():
    prompt = rule_drills_prompt("", _SECTIONS, [], 5, [], "fr")

    assert "« ce jeu »" in prompt
    assert "Aucune scène n'est fournie" in prompt
    assert "DÉJÀ posées" not in prompt


def test_review_prompt_carries_the_section_the_answer_and_the_verdicts():
    prompt = rule_drill_review_prompt(
        "Brumes", "Combat", _SECTIONS["Combat"], "Un joueur frappe le garde.",
        "Une attaque réussit si le jet dépasse la Garde.", "Demandez un jet contre la Garde.",
        "Je demande un jet d'attaque.", "fr")

    assert "section « Combat »" in prompt
    assert "Décision du MJ :\nJe demande un jet d'attaque." in prompt
    assert '"right"' in prompt and '"partial"' in prompt and '"off"' in prompt
    assert "français" in prompt


def test_clean_keeps_complete_drills_and_normalizes_the_scene_number():
    out = _clean_drills([
        {"scene": 2, "situation": " S ", "section": " Combat ", "excerpt": " E ", "ruling": " R "},
        {"scene": "1", "situation": "S", "section": "Repos", "excerpt": "E", "ruling": "R"},
        {"scene": -3, "situation": "S", "section": "Repos", "excerpt": "E", "ruling": "R"},
        {"scene": True, "situation": "S", "section": "Repos", "excerpt": "E", "ruling": "R"},
        {"scene": 1, "situation": "S", "section": "Repos", "excerpt": " ", "ruling": "R"},
        {"scene": 1, "situation": "S", "section": "Repos", "excerpt": "E"},
        "pas un objet",
    ])

    assert [d.model_dump() for d in out] == [
        {"scene": 2, "situation": "S", "section": "Combat", "excerpt": "E", "ruling": "R"},
        {"scene": 1, "situation": "S", "section": "Repos", "excerpt": "E", "ruling": "R"},
        {"scene": 0, "situation": "S", "section": "Repos", "excerpt": "E", "ruling": "R"},
        {"scene": 0, "situation": "S", "section": "Repos", "excerpt": "E", "ruling": "R"},
    ]
    assert _clean_drills({"drills": []}) == []


def test_drills_route_returns_the_series(client):
    llm = FakeLLM('{"drills": [{"scene": 1, "situation": "Un joueur frappe.", "section": "Combat", '
                  '"excerpt": "Une attaque réussit si le jet dépasse la Garde.", "ruling": "Jet contre la Garde."}]}')
    app.dependency_overrides[get_llm_provider] = lambda: llm

    response = client.post("/generate/rule-drills", json={
        "system_name": "Brumes", "sections": _SECTIONS, "scenes": _SCENES, "count": 3})

    assert response.status_code == 200
    assert response.json() == {"drills": [{
        "scene": 1, "situation": "Un joueur frappe.", "section": "Combat",
        "excerpt": "Une attaque réussit si le jet dépasse la Garde.", "ruling": "Jet contre la Garde."}]}
    assert "Écris 3 situations" in llm.prompt and "[1] La crypte" in llm.prompt
    assert isinstance(llm.output_format, dict), "sortie structurée demandée au modèle"


def test_drills_route_refuses_a_request_without_rules(client):
    app.dependency_overrides[get_llm_provider] = lambda: FakeLLM("{}")

    response = client.post("/generate/rule-drills", json={"sections": {"Combat": "  "}})

    assert response.status_code == 422


def test_drills_route_reports_an_unusable_answer(client):
    app.dependency_overrides[get_llm_provider] = lambda: FakeLLM("Je ne sais pas.")

    response = client.post("/generate/rule-drills", json={"sections": _SECTIONS})

    assert response.status_code == 502
    assert response.json() == {"detail": "Le modèle n'a pas renvoyé de série exploitable."}


_REVIEW_BODY = {
    "system_name": "Brumes", "section_title": "Combat", "section_text": _SECTIONS["Combat"],
    "situation": "Un joueur frappe le garde.", "excerpt": "Une attaque réussit si le jet dépasse la Garde.",
    "ruling": "Jet contre la Garde.", "answer": "Je demande un jet d'attaque."}


def test_review_route_returns_the_verdict(client):
    llm = FakeLLM('{"verdict": "Partial", "feedback": " Il manque la Garde. "}')
    app.dependency_overrides[get_llm_provider] = lambda: llm

    response = client.post("/generate/rule-drill-review", json=_REVIEW_BODY)

    assert response.status_code == 200
    assert response.json() == {"verdict": "partial", "feedback": "Il manque la Garde."}
    assert llm.temperature == 0.2


def test_review_route_refuses_an_empty_answer(client):
    app.dependency_overrides[get_llm_provider] = lambda: FakeLLM("{}")

    response = client.post("/generate/rule-drill-review", json={**_REVIEW_BODY, "answer": "  "})

    assert response.status_code == 422


@pytest.mark.parametrize("answer", [
    "Je ne sais pas.",
    '{"verdict": "bravo", "feedback": "ok"}',
    '{"verdict": "right", "feedback": ""}',
])
def test_review_route_reports_an_unusable_answer(client, answer):
    app.dependency_overrides[get_llm_provider] = lambda: FakeLLM(answer)

    response = client.post("/generate/rule-drill-review", json=_REVIEW_BODY)

    assert response.status_code == 502
    assert response.json() == {"detail": "Le modèle n'a pas renvoyé de comparaison exploitable."}
