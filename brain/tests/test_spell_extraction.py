"""Relevé de sorts dans un texte de règles : prompt, nettoyage et route."""
from __future__ import annotations

import json

import pytest
from fastapi.testclient import TestClient

from app.api.deps import get_llm_provider
from app.application.spell_location import locate_spells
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
    assert "Ne recopie PAS la description" in prompt
    assert "ne traduis" in prompt
    assert '{"spells": []}' in prompt


def test_prompt_without_field_title_or_avoided_name():
    prompt = spell_extraction_prompt("", "", _TEXT, [], [])

    assert "« ce jeu »" in prompt
    assert "— extrait (SEULE source autorisée)" in prompt
    assert '"values": {}' in prompt
    assert "DÉJÀ relevés" not in prompt


_BOOK = (
    "## Magic › Fire Spells\n\n"
    "CANTRIP\n\n"
    "### Flame Dart 1 Action\n\n"
    "Range: 10. Damage: 1d10. On crit: Smoldering.\n\n"
    "High Levels: +5 damage every 5th level.\n\n"
    "TIER 1\n\n"
    "### Ignite 2 Actions\n\n"
    "Range: 10. Damage: 4d10 to a Smoldering target.\n\n"
    "Upcast: +10 damage.\n\n"
    "TIER 2\n\n"
    "### Enchant Weapon 1 Action\n\n"
    "Concentration: 1 min. Reach: 8."
)


def test_the_description_of_a_spell_is_the_slice_of_the_book_that_follows_its_name():
    spells = locate_spells([
        {"name": "Flame Dart", "level": "Cantrip", "school": "Fire", "start": "CANTRIP"},
        {"name": "Ignite", "level": 1, "school": "Fire", "start": "TIER 1"},
        {"name": "Enchant Weapon", "level": "2", "school": None, "start": "TIER 2"},
    ], _BOOK)

    assert [s.name for s in spells] == ["Flame Dart", "Ignite", "Enchant Weapon"]
    # Mot pour mot, jusqu'à la ligne qui ouvre le sort suivant : rien n'est réécrit.
    assert spells[0].description == (
        "1 Action\n\nRange: 10. Damage: 1d10. On crit: Smoldering.\n\nHigh Levels: +5 damage every 5th level.")
    assert spells[1].description == "2 Actions\n\nRange: 10. Damage: 4d10 to a Smoldering target.\n\nUpcast: +10 damage."
    assert spells[2].description == "1 Action\n\nConcentration: 1 min. Reach: 8."
    assert all(spell.description in _BOOK for spell in spells)
    # Le passage cité est le début de la description : le Core le retrouve dans le texte.
    assert [s.excerpt for s in spells] == ["1 Action", "2 Actions", "1 Action"]
    assert (spells[1].level, spells[1].school, spells[2].school) == ("1", "Fire", "")


def test_spells_are_put_back_in_the_order_of_the_book_whatever_the_order_of_the_answer():
    spells = locate_spells([
        {"name": "Ignite", "start": "TIER 1"},
        {"name": "Flame Dart", "start": "CANTRIP"},
    ], _BOOK)
    assert [s.name for s in spells] == ["Flame Dart", "Ignite"]
    assert spells[0].description.endswith("every 5th level.")


def test_without_its_first_words_a_spell_is_found_by_its_name():
    spells = locate_spells([{"name": "Flame Dart"}, {"name": "ignite", "start": "des mots absents du texte"}], _BOOK)
    assert [s.name for s in spells] == ["Flame Dart", "ignite"]
    # Sans la ligne du niveau comme repère, elle reste en fin de la description précédente.
    assert spells[0].description.endswith("every 5th level.\n\nTIER 1")
    assert spells[1].description.startswith("2 Actions")


def test_a_spell_whose_name_is_not_in_the_text_is_left_out():
    """Inventé, traduit ou venu d'un autre jeu : un petit modèle avait traduit 18 noms sur 18."""
    spells = locate_spells([
        {"name": "Dard de flamme", "start": "CANTRIP"},
        {"name": "Fireball", "start": "TIER 3"},
        {"name": "Ignite", "start": "TIER 1"},
    ], _BOOK)
    assert [s.name for s in spells] == ["Ignite"]


def test_a_spell_only_named_at_the_very_end_has_no_description():
    assert locate_spells([{"name": "Reach: 8."}], _BOOK) == []


def test_malformed_entries_values_and_duplicates():
    spells = locate_spells([
        {"name": " Flame Dart ", "level": 0, "start": "CANTRIP",
         "values": {"Portée": " 10 ", "Coût": 2, "Vide": " ", " ": "x", "Liste": ["a"]}},
        {"name": "Flame Dart", "start": "CANTRIP"},
        {"name": "Ignite", "start": "TIER 1", "values": ["x"]},
        {"name": ""},
        "pas un objet",
    ], _BOOK)
    assert [s.name for s in spells] == ["Flame Dart", "Ignite"]
    assert spells[0].level == "0"
    assert spells[0].values == {"Portée": "10", "Coût": "2"}
    assert spells[1].values == {}
    assert locate_spells(None, _BOOK) == []
    assert locate_spells({"name": "x"}, _BOOK) == []


def test_a_spell_without_school_takes_the_one_named_by_the_section_title():
    from app.application.spell_location import school_from_title

    assert school_from_title("Magic › Fire Spells") == "Fire"
    assert school_from_title("Sorts de foudre") == "Foudre"
    assert school_from_title("Magie › Sortilèges d'ombre") == "Ombre"
    assert school_from_title("Combat") == ""
    assert school_from_title("") == ""
    spells = locate_spells([{"name": "Flame Dart", "start": "CANTRIP"},
                            {"name": "Ignite", "school": "Pyromancie", "start": "TIER 1"}],
                           _BOOK, "Magic › Fire Spells")
    assert [s.school for s in spells] == ["Fire", "Pyromancie"]


def test_a_long_first_line_gives_a_short_excerpt():
    text = "### Mur de feu\n\n" + "Un mur de flammes se dresse devant vous " * 12
    spell = locate_spells([{"name": "Mur de feu"}], text)[0]
    assert len(spell.excerpt) <= 160 and spell.description.startswith(spell.excerpt)


def test_route_returns_the_text_of_the_rules_not_the_words_of_the_model(client):
    llm = FakeLLM(json.dumps({"spells": [
        {"name": "Éclair de givre", "level": "1", "school": "Évocation", "values": {"Portée": "18 m"},
         "start": "### Éclair de givre",
         # Un modèle qui écrirait quand même une description : elle est ignorée.
         "description": "Un rayon glacé inventé par le modèle.", "excerpt": "Un rayon glacé"},
        {"name": "Sort absent du texte", "start": "nulle part"},
    ]}))
    app.dependency_overrides[get_llm_provider] = lambda: llm

    response = client.post("/generate/spell-extraction", json={
        "system_name": "Brumes", "section_title": "Magie", "text": _TEXT,
        "fields": _FIELDS, "avoid": ["Voile de brume"]})

    assert response.status_code == 200
    assert response.json() == {"spells": [{
        "name": "Éclair de givre", "level": "1", "school": "Évocation",
        "description": "Niveau 1 — Évocation. Portée : 18 m.\nUn trait de givre frappe une cible : 2d6 dégâts de froid.",
        "values": {"Portée": "18 m"}, "excerpt": "Niveau 1 — Évocation. Portée : 18 m."}]}
    assert llm.temperature == 0.1
    assert llm.output_format["required"] == ["spells"]
    assert "description" not in llm.output_format["properties"]["spells"]["items"]["properties"]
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


def test_prompt_asks_for_one_way_to_write_levels_and_schools():
    """D'un morceau à l'autre, l'IA écrivait « 1 », « Niveau 1 », « Tour », « Cantrip »…"""
    from app.application.prompts.spell_extraction import spell_extraction_prompt

    prompt = spell_extraction_prompt("Nimble", "Magie", "Zap. Portée 8.", [], [])
    assert "par son SEUL nombre" in prompt
    assert "jamais « Niveau 1 »" in prompt
    assert "« Tour de magie » si le texte est en français" in prompt
    assert "sans « Sorts de »" in prompt
