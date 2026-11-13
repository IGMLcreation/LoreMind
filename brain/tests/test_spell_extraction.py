"""Relevé de sorts dans un texte de règles : prompt, nettoyage et route."""
from __future__ import annotations

import json

import pytest
from fastapi.testclient import TestClient

from app.api.deps import get_llm_provider
from app.api.routers.spells import _clean_spells
from app.application.prompts.spell_extraction import spell_extraction_prompt
from app.main import app

_SECRET = "secret-de-test"
_TEXT = (
    "### Éclair de givre\nNiveau 1 — Évocation. Portée : 18 m.\n"
    "Un trait de givre frappe une cible : 2d6 dégâts de froid."
)
_FIELDS = [{"name": "Portée", "type": "TEXT"}, {"name": "Coût", "type": "NUMBER"}, {"name": " ", "type": "TEXT"}]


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


def test_prompt_carries_text_fields_avoided_names_and_fidelity_rules():
    prompt = spell_extraction_prompt("Brumes", "Magie", _TEXT, _FIELDS, ["Voile de brume", " "])

    assert "« Brumes »" in prompt
    assert "section « Magie »" in prompt
    assert "Un trait de givre frappe une cible" in prompt
    assert "- Portée (texte)" in prompt
    assert "- Coût (nombre)" in prompt
    assert "-  (" not in prompt, "un champ sans nom n'est pas envoyé"
    assert "- Voile de brume" in prompt
    assert "MOT POUR MOT" in prompt
    assert "EXACTEMENT comme dans le texte" in prompt
    assert "Ne résume" in prompt
    assert "ne traduis" in prompt
    assert '{"spells": []}' in prompt


def test_prompt_without_field_title_or_avoided_name():
    prompt = spell_extraction_prompt("", "", _TEXT, [], [])

    assert "« ce jeu »" in prompt
    assert "— extrait (SEULE source autorisée)" in prompt
    assert '"values": {}' in prompt
    assert "DÉJÀ relevés" not in prompt


def test_clean_spells_keeps_complete_entries_and_stringifies_values():
    spells = _clean_spells([
        {"name": " Éclair ", "level": 1, "school": None, "description": " Un trait. ",
         "values": {"Portée": " 18 m ", "Coût": 2, "Vide": " ", " ": "x", "Liste": ["a"]}, "excerpt": " Un trait. "},
        {"name": "Sans description", "description": " ", "excerpt": "Un passage."},
        {"name": "Sans passage", "description": "Un effet."},
        {"name": "", "description": "Un effet.", "excerpt": "Un passage."},
        {"name": "Valeurs mal formées", "description": "Un effet.", "excerpt": "Un passage.", "values": ["x"]},
        "pas un objet",
    ])

    assert [s.name for s in spells] == ["Éclair", "Valeurs mal formées"]
    assert spells[0].level == "1"
    assert spells[0].school == ""
    assert spells[0].description == "Un trait."
    assert spells[0].values == {"Portée": "18 m", "Coût": "2"}
    assert spells[1].values == {}
    assert _clean_spells(None) == []
    assert _clean_spells({"name": "x"}) == []


def test_route_returns_cleaned_spells_with_low_temperature(client):
    llm = FakeLLM(json.dumps({"spells": [
        {"name": "Éclair de givre", "level": "1", "school": "Évocation",
         "description": "Un trait de givre frappe une cible : 2d6 dégâts de froid.",
         "values": {"Portée": "18 m"}, "excerpt": "Un trait de givre frappe une cible"},
        {"name": "Incomplet"},
    ]}))
    app.dependency_overrides[get_llm_provider] = lambda: llm

    response = client.post("/generate/spell-extraction", json={
        "system_name": "Brumes", "section_title": "Magie", "text": _TEXT,
        "fields": _FIELDS, "avoid": ["Voile de brume"]})

    assert response.status_code == 200
    assert response.json() == {"spells": [{
        "name": "Éclair de givre", "level": "1", "school": "Évocation",
        "description": "Un trait de givre frappe une cible : 2d6 dégâts de froid.",
        "values": {"Portée": "18 m"}, "excerpt": "Un trait de givre frappe une cible"}]}
    assert llm.temperature == 0.1
    assert llm.output_format["required"] == ["spells"]
    assert "- Voile de brume" in llm.prompt


def test_route_rejects_empty_text_and_reports_unusable_answer(client):
    llm = FakeLLM("pas du JSON")
    app.dependency_overrides[get_llm_provider] = lambda: llm

    assert client.post("/generate/spell-extraction", json={"text": "  "}).status_code == 422
    assert llm.prompt is None, "aucun appel au modèle sans texte"

    response = client.post("/generate/spell-extraction", json={"text": _TEXT})
    assert response.status_code == 502
    assert "exploitable" in response.json()["detail"]


def test_route_with_no_spell_returns_empty_list(client):
    app.dependency_overrides[get_llm_provider] = lambda: FakeLLM('{"spells": []}')

    response = client.post("/generate/spell-extraction", json={"text": "Une nuit complète rend tous les PV."})

    assert response.status_code == 200
    assert response.json() == {"spells": []}
