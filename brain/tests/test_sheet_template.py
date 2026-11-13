"""Modèle de fiche proposé à partir des règles : prompt, nettoyage et route."""
from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from app.api.deps import get_llm_provider
from app.api.routers.generation import _clean_sheet_fields
from app.application.prompts.sheet_template import sheet_template_prompt
from app.main import app

_SECRET = "secret-de-test"
_SECTIONS = {"Création de personnage": "Six caractéristiques : Force, Agilité…", "Combat": "Les PV…"}


class FakeLLM:
    def __init__(self, response: str) -> None:
        self.response = response
        self.prompt: str | None = None
        self.output_format: object = None

    async def generate(self, prompt: str, *, output_format=None, temperature=None) -> str:
        self.prompt = prompt
        self.output_format = output_format
        return self.response


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setenv("INTERNAL_SHARED_SECRET", _SECRET)
    with TestClient(app) as test_client:
        test_client.headers["X-Internal-Secret"] = _SECRET
        yield test_client
    app.dependency_overrides.clear()


def test_prompt_contains_rules_existing_fields_sheet_and_language():
    prompt = sheet_template_prompt(
        "character", "Nimble", {**_SECTIONS, "Vide": "   "}, ["Histoire", "  "], "en")

    assert "PERSONNAGE JOUEUR" in prompt
    assert "« Nimble »" in prompt
    assert "### Création de personnage\nSix caractéristiques : Force, Agilité…" in prompt
    assert "### Vide" not in prompt, "une section sans contenu n'est pas envoyée"
    assert "- Histoire" in prompt
    assert "SEULE source autorisée" in prompt
    assert '{"fields": []}' in prompt
    assert "anglais" in prompt


def test_prompt_adapts_to_the_sheet_and_omits_the_existing_block_when_empty():
    enemy = sheet_template_prompt("enemy", "", _SECTIONS, [], "fr")
    assert "ENNEMI" in enemy
    assert "« ce jeu »" in enemy
    assert "DÉJÀ présents" not in enemy
    assert "PERSONNAGE NON-JOUEUR" in sheet_template_prompt("npc", "X", _SECTIONS, [], "fr")


def test_clean_keeps_well_formed_fields_and_normalizes_them():
    out = _clean_sheet_fields([
        {"name": "  Caractéristiques ", "type": "key_value_list", "labels": ["Force", " ", 3], "source": " Combat "},
        {"name": "PV", "type": "NUMBER"},
        {"name": "", "type": "TEXT"},
        {"name": "Sans type"},
        {"name": ["liste"], "type": "TEXT"},
        "pas un objet",
    ])

    assert [f.model_dump() for f in out] == [
        {"name": "Caractéristiques", "type": "KEY_VALUE_LIST", "labels": ["Force", "3"], "source": "Combat"},
        {"name": "PV", "type": "NUMBER", "labels": [], "source": ""},
    ]
    assert _clean_sheet_fields({"fields": []}) == []


def test_route_returns_the_proposed_fields(client):
    llm = FakeLLM('{"fields": [{"name": "Points de vie", "type": "NUMBER", "labels": [], "source": "Combat"}]}')
    app.dependency_overrides[get_llm_provider] = lambda: llm

    response = client.post("/generate/sheet-template", json={
        "sheet": "enemy", "system_name": "Nimble", "sections": _SECTIONS, "existing_fields": ["Butin"]})

    assert response.status_code == 200
    assert response.json() == {
        "fields": [{"name": "Points de vie", "type": "NUMBER", "labels": [], "source": "Combat"}]}
    assert "ENNEMI" in llm.prompt and "- Butin" in llm.prompt
    assert isinstance(llm.output_format, dict), "sortie structurée demandée au modèle"


def test_route_refuses_a_request_without_rules(client):
    app.dependency_overrides[get_llm_provider] = lambda: FakeLLM("{}")

    response = client.post("/generate/sheet-template", json={"sheet": "character", "sections": {"Combat": "  "}})

    assert response.status_code == 422


def test_route_reports_an_unusable_answer(client):
    app.dependency_overrides[get_llm_provider] = lambda: FakeLLM("Je ne sais pas.")

    response = client.post("/generate/sheet-template", json={"sheet": "character", "sections": _SECTIONS})

    assert response.status_code == 502
    assert response.json() == {"detail": "Le modèle n'a pas renvoyé de fiche exploitable."}
