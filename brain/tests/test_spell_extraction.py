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
    # Mot pour mot, de la ligne de niveau qui ouvre le sort à celle qui ouvre le suivant :
    # rien n'est réécrit, seul le nom (déjà dans le titre de la fiche) est retiré.
    assert spells[0].description == (
        "CANTRIP\n\n1 Action\n\nRange: 10. Damage: 1d10. On crit: Smoldering.\n\n"
        "High Levels: +5 damage every 5th level.")
    assert spells[1].description == (
        "TIER 1\n\n2 Actions\n\nRange: 10. Damage: 4d10 to a Smoldering target.\n\nUpcast: +10 damage.")
    assert spells[2].description == "TIER 2\n\n1 Action\n\nConcentration: 1 min. Reach: 8."
    assert all(part in _BOOK for spell in spells for part in spell.description.split("\n\n"))
    # Le passage cité est le début de ce qui suit le nom, assez long pour faire foi : le Core
    # le retrouve dans le texte, aux espaces près.
    assert [s.excerpt for s in spells] == [
        "1 Action Range: 10. Damage: 1d10. On crit: Smoldering.",
        "2 Actions Range: 10. Damage: 4d10 to a Smoldering target.",
        "1 Action Concentration: 1 min. Reach: 8."]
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
    # Même sans repère donné par le modèle, la ligne de niveau placée au-dessus du nom ouvre
    # le sort : elle ne reste pas en fin de la description précédente.
    assert spells[0].description.endswith("every 5th level.")
    assert spells[1].description.startswith("TIER 1\n\n2 Actions")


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
    # Le niveau écrit dans le livre (« CANTRIP ») prime sur celui du modèle (0).
    assert spells[0].level == "Cantrip"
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


_NIMBLE = (
    "Upcast: +10 damage.\n\nCANTRIP\n\n### Withering Touch 1 Action\n\n"
    "Reach: 1. Damage: 1d12. On damage, target is considered undead for 1 round.\n\n"
    "High Levels: +6 damage every 5th level.\n\nTIER 1\n\n### Shadow Trap 1 Action\n\n"
    "Reaction: When an enemy moves next to an ally within Reach 8.\n\nDamage: 2d12.\n"
)


def test_a_short_first_line_is_extended_so_that_the_excerpt_proves_something():
    """« 1 Action » seul ne passe pas la vérification du Core (25 caractères au moins)."""
    spells = locate_spells([{"name": "Withering Touch"}, {"name": "Shadow Trap"}], _NIMBLE)
    assert spells[0].excerpt == "1 Action Reach: 1. Damage: 1d12. On damage, target is considered undead for 1 round."
    assert spells[1].excerpt == "1 Action Reaction: When an enemy moves next to an ally within Reach 8."
    # Le passage se retrouve dans le texte, aux espaces près — ce que compare le Core.
    flat = " ".join(_NIMBLE.replace("#", " ").split())
    assert all(spell.excerpt in flat and len(spell.excerpt) >= 25 for spell in spells)


def test_the_level_line_above_the_name_opens_the_spell_instead_of_closing_the_previous_one():
    by_name = locate_spells([{"name": "Withering Touch"}, {"name": "Shadow Trap"}], _NIMBLE)
    by_start = locate_spells([{"name": "Withering Touch", "start": "CANTRIP"},
                              {"name": "Shadow Trap", "start": "TIER 1"}], _NIMBLE)
    for spells in (by_name, by_start):
        assert spells[0].description == (
            "CANTRIP\n\n1 Action\n\nReach: 1. Damage: 1d12. On damage, target is considered undead for 1 round.\n\n"
            "High Levels: +6 damage every 5th level.")
        assert spells[1].description.startswith("TIER 1\n\n1 Action\n\nReaction: When an enemy")
    # Une ligne ordinaire au-dessus du nom reste au sort précédent.
    plain = "### Brume\n\nLa brume se lève sur la lande.\n\nDurée : 1 min\n\n### Givre\n\nLe sol gèle sous vos pas, d'un coup."
    brume, givre = locate_spells([{"name": "Brume"}, {"name": "Givre"}], plain)
    assert brume.description.endswith("Durée : 1 min") and givre.description.startswith("Le sol gèle")


def test_the_level_is_read_on_the_level_line_of_the_book_before_the_answer_of_the_model():
    text = ("TIER 2, AOE\n\n### Enchant Weapon 1 Action\n\nConcentration: 1 min. Reach: 8. A weapon you choose glows.\n\n"
            "TOUR DE MAGIE\n\n### Souffle de vie 1 Action\n\nPortée : 6. Restaure 1d4 PV à une créature mourante.\n\n"
            "CANTRIP\n\n### Zap 1 Action\n\nRange: 8. Damage: 2d8 lightning to one target you can see.\n")
    spells = locate_spells([{"name": "Enchant Weapon"}, {"name": "Souffle de vie", "level": "1"},
                            {"name": "Zap", "level": ""}], text)
    assert [spell.level for spell in spells] == ["2", "Tour de magie", "Cantrip"]
    # Sans ligne de niveau au-dessus du nom, le niveau est celui que donne le modèle.
    plain = "### Brume\n\nLa brume se lève sur la lande et cache tout ce qui s'y trouve."
    assert locate_spells([{"name": "Brume", "level": "3"}], plain)[0].level == "3"
    utility = "TOUR DE MAGIE UTILITÉ DE FOUDRE\n\n### Zap\n\nPortée : 8. Une étincelle frappe la cible."
    assert locate_spells([{"name": "Zap"}], utility)[0].level == "Tour de magie"


def test_the_school_is_read_in_a_translated_title_too():
    from app.application.spell_location import school_from_title
    assert school_from_title("Magie > Sorts de feu") == "Feu"
    assert school_from_title("Magie › Sorts radiants") == "Radiants"


def test_a_magic_item_is_not_a_spell():
    text = ("### Flacon de Coup de Glaçage\n\nFlacon très rare, Niveau 8 (1 charge) Recharge : laisser le flacon "
            "au fond d'un lac.\n\n### Wand of Sparks\n\nUncommon wand, Tier 1 (3 charges). Cast Spark.\n\n"
            "### Étincelle\n\nUne étincelle jaillit de vos doigts et frappe une cible à portée, rarement deux.\n")
    spells = locate_spells([{"name": "Flacon de Coup de Glaçage"}, {"name": "Wand of Sparks"},
                            {"name": "Étincelle"}], text)
    assert [spell.name for spell in spells] == ["Étincelle"]


def test_a_level_is_not_the_name_of_a_spell():
    """Tableau des prix de parchemins : « Tour de magie | 10 po », « Sort de Niveau 1 | 35 po »."""
    table = ("| Tour de magie | 10 po | Sort de Niveau 5 | 3 000 po |\n| Sort de Niveau 1 | 35 po | Tier 6 | 10 000 po |\n\n"
             "### Étincelle\n\nUne étincelle jaillit de vos doigts et frappe une cible à portée.\n")
    spells = locate_spells([{"name": "Tour de magie"}, {"name": "Sort de Niveau 1"}, {"name": "Tier 6"},
                            {"name": "Cantrip"}, {"name": "Level 3 spell"}, {"name": "Étincelle"}], table)
    assert [spell.name for spell in spells] == ["Étincelle"]


class ScriptedLLM:
    def __init__(self, *responses: str) -> None:
        self.responses = list(responses)
        self.prompts: list[str] = []

    async def generate(self, prompt: str, *, output_format=None, temperature=None) -> str:
        self.prompts.append(prompt)
        return self.responses[min(len(self.prompts), len(self.responses)) - 1]


_SIX = "".join(f"### Sort {n}\n\nLe sort numéro {n} frappe une cible à portée et lui inflige des dégâts.\n\n"
               for n in range(1, 7))


def test_route_asks_again_when_most_headings_have_no_spell(client):
    llm = ScriptedLLM(
        json.dumps({"spells": [{"name": "Sort 1"}, {"name": "Sort 2"}]}),
        # Relance : les sorts manquants, et un « sort » qui n'est pas un intertitre (écarté).
        json.dumps({"spells": [{"name": "Sort 3"}, {"name": "Sort 4"}, {"name": "Sort 5"}, {"name": "Sort 6"},
                               {"name": "dégâts"}]}))
    app.dependency_overrides[get_llm_provider] = lambda: llm

    response = client.post("/generate/spell-extraction", json={"system_name": "Jeu", "text": _SIX})

    assert [spell["name"] for spell in response.json()["spells"]] == [f"Sort {n}" for n in range(1, 7)]
    assert len(llm.prompts) == 2
    assert "- Sort 1" in llm.prompts[1] and "- Sort 2" in llm.prompts[1]
    # Les sorts déjà relevés ne sont pas découpés par la relance.
    assert response.json()["spells"][0]["description"] == "Le sort numéro 1 frappe une cible à portée et lui inflige des dégâts."


def test_route_does_not_ask_again_when_the_answer_is_complete_or_empty(client):
    complete = ScriptedLLM(json.dumps({"spells": [{"name": f"Sort {n}"} for n in range(1, 7)]}))
    app.dependency_overrides[get_llm_provider] = lambda: complete
    assert len(client.post("/generate/spell-extraction", json={"text": _SIX}).json()["spells"]) == 6
    assert len(complete.prompts) == 1

    none = ScriptedLLM(json.dumps({"spells": []}))
    app.dependency_overrides[get_llm_provider] = lambda: none
    assert client.post("/generate/spell-extraction", json={"text": _SIX}).json() == {"spells": []}
    assert len(none.prompts) == 1


def test_route_stops_asking_when_a_pass_finds_nothing_new(client):
    llm = ScriptedLLM(json.dumps({"spells": [{"name": "Sort 1"}]}), json.dumps({"spells": []}))
    app.dependency_overrides[get_llm_provider] = lambda: llm
    assert len(client.post("/generate/spell-extraction", json={"text": _SIX}).json()["spells"]) == 1
    assert len(llm.prompts) == 2


def test_prompt_says_that_an_item_is_not_a_spell():
    prompt = spell_extraction_prompt("Nimble", "Équipement", "Texte.", [], [])
    assert "Un OBJET n'est pas un sort" in prompt and "parchemin" in prompt and "baguette" in prompt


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
        "values": {"Portée": "18 m"},
        "excerpt": "Niveau 1 — Évocation. Portée : 18 m. Un trait de givre frappe une cible : 2d6 dégâts de froid."}]}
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
