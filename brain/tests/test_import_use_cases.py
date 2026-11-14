"""Tests des use cases d'import via FAKES (ports LLM + extracteur PDF).

Exerce la chaîne map-reduce complète (extraction → chunking → MAP → REDUCE →
streaming d'événements) SANS réseau ni vrai PDF. `chunk_text` est monkeypatché
pour un découpage déterministe (le chunking est testé à part). `asyncio.sleep`
est neutralisé pour que les backoffs de retry n'imposent aucune attente.
"""
from __future__ import annotations

import pytest

from app.application.import_campaign import ImportCampaignUseCase
from app.application.import_rules import ImportRulesUseCase
from app.domain.models import ExtractedDocument, ExtractedPage
from app.domain.ports import LLMProviderError


# --- fakes ---------------------------------------------------------------------

class FakeExtractor:
    def __init__(self, doc: ExtractedDocument) -> None:
        self._doc = doc

    def extract(self, pdf_bytes: bytes) -> ExtractedDocument:
        return self._doc


class ScriptedLLM:
    """Rejoue une réponse par appel (la dernière est répétée si on dépasse)."""

    def __init__(self, responses: list) -> None:
        self._responses = list(responses)
        self.calls = 0

    async def generate(self, prompt: str, *, output_format=None, temperature=None) -> str:
        r = self._responses[min(self.calls, len(self._responses) - 1)]
        self.calls += 1
        if isinstance(r, Exception):
            raise r
        return r


class ContentLLM:
    """Répond selon le CONTENU du prompt (chunk) : (sous-chaîne → réponse/exception)."""

    def __init__(self, rules: list) -> None:
        self._rules = rules

    async def generate(self, prompt: str, *, output_format=None, temperature=None) -> str:
        for sub, r in self._rules:
            if sub in prompt:
                if isinstance(r, Exception):
                    raise r
                return r
        raise AssertionError(f"aucune règle ContentLLM ne matche : {prompt[:60]!r}")


def _doc(text: str = "Texte du PDF.", *, ocr: bool = False) -> ExtractedDocument:
    return ExtractedDocument(pages=[ExtractedPage(index=0, text=text, used_ocr=ocr)])


@pytest.fixture
def no_sleep(monkeypatch):
    async def _noop(_d):
        return None
    monkeypatch.setattr("asyncio.sleep", _noop)


@pytest.fixture
def one_chunk(monkeypatch):
    monkeypatch.setattr("app.application.import_rules.chunk_text", lambda *a, **k: ["chunk"])
    monkeypatch.setattr("app.application.import_campaign.chunk_text", lambda *a, **k: ["chunk"])


# --- import de règles ----------------------------------------------------------

async def test_rules_execute_returns_merged_sections(one_chunk):
    llm = ScriptedLLM(['{"Combat":"## Combat\\nrègles de combat"}'])
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc(ocr=True)))
    result = await uc.execute(b"pdf")
    assert result.sections == {"Combat": "## Combat\nrègles de combat"}
    assert result.page_count == 1
    assert result.ocr_page_count == 1


async def test_rules_stream_emits_extracting_start_progress_done(one_chunk):
    llm = ScriptedLLM(['{"Magie":"sorts"}'])
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc()))
    events = [e async for e in uc.stream(b"pdf")]
    types = [e["type"] for e in events]
    assert types[0] == "extracting"
    assert types[1] == "start"
    assert "progress" in types
    done = events[-1]
    assert done["type"] == "done"
    assert done["sections"] == {"Magie": "sorts"}


async def test_rules_stream_skips_failed_chunk_but_continues(monkeypatch, no_sleep):
    monkeypatch.setattr("app.application.import_rules.chunk_text",
                        lambda *a, **k: ["AAA premier", "BBB second"])
    llm = ContentLLM([
        ("Traduis ces titres", '{"titles": {"Magie": "Magic"}}'),
        ("Traduis cet extrait", "spells"),
        ("AAA premier", LLMProviderError("HTTP 503 saturé")),
        ("BBB second", '{"Magie":"sorts"}'),
    ])
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc()))
    events = [e async for e in uc.stream(b"pdf")]
    types = [e["type"] for e in events]
    assert "chunk_failed" in types
    done = events[-1]
    assert done["type"] == "done"
    assert done["sections"] == {"Magie": "sorts"}
    assert done["skipped"] == 1
    # Règles en deux langues : livre en français (« Texte du PDF. ») → traduction anglaise.
    assert done["source_language"] == "fr"
    assert done["sections_by_language"] == {"fr": {"Magie": "sorts"}, "en": {"Magic": "spells"}}
    assert any(e["type"] == "status" and "anglais" in e["message"] for e in events)


async def test_rules_stream_keeps_the_source_language_when_translation_fails(monkeypatch, no_sleep):
    monkeypatch.setattr("app.application.import_rules.chunk_text", lambda *a, **k: ["The rules of the game"])
    llm = ContentLLM([
        ("Traduis ces titres", LLMProviderError("HTTP 503 saturé")),
        ("The rules of the game", '{"Combat":"Each round, you roll the dice."}'),
    ])
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc("The rules of the game are simple and you can play.")))
    events = [e async for e in uc.stream(b"pdf")]
    done = events[-1]
    assert done["type"] == "done"
    assert done["source_language"] == "en"
    assert done["sections_by_language"] == {"en": {"Combat": "Each round, you roll the dice."}}
    assert any(e["type"] == "status" and "impossible" in e["message"] for e in events)


async def test_rules_stream_hands_over_the_extraction_before_translating(monkeypatch, no_sleep):
    monkeypatch.setattr("app.application.import_rules.chunk_text", lambda *a, **k: ["BBB second"])
    llm = ContentLLM([
        ("Traduis ces titres", '{"titles": {"Magie": "Magic"}}'),
        ("Traduis cet extrait", "spells"),
        ("BBB second", '{"Magie":"sorts"}'),
    ])
    events = [e async for e in ImportRulesUseCase(llm, FakeExtractor(_doc())).stream(b"pdf")]
    types = [e["type"] for e in events]
    extracted = events[types.index("extracted")]
    assert extracted["sections"] == {"Magie": "sorts"}
    assert extracted["source_language"] == "fr"
    assert extracted["page_count"] == 1
    # L'extraction part avant le premier message de traduction.
    first_translation = next(i for i, e in enumerate(events)
                             if e["type"] == "status" and "Traduction" in e["message"])
    assert types.index("extracted") < first_translation
    assert events[-1]["untranslated"] == []


async def test_rules_stream_reports_the_sections_left_untranslated(monkeypatch, no_sleep):
    monkeypatch.setattr("app.application.import_rules.chunk_text", lambda *a, **k: ["BBB second"])
    llm = ContentLLM([
        ("Traduis ces titres", '{"titles": {"Magie": "Magic", "Combat": "Fighting"}}'),
        ("Extrait :\nles sorts", LLMProviderError("HTTP 503 saturé")),
        ("Extrait :\nles coups", "blows"),
        ("BBB second", '{"Magie":"les sorts","Combat":"les coups"}'),
    ])
    events = [e async for e in ImportRulesUseCase(llm, FakeExtractor(_doc())).stream(b"pdf")]
    done = events[-1]
    assert done["type"] == "done"
    assert done["untranslated"] == ["Magie"]
    assert done["sections_by_language"]["en"] == {"Magie": "les sorts", "Fighting": "blows"}
    assert any(e["type"] == "status" and "incomplète" in e["message"] for e in events)


def test_rules_translation_runs_one_at_a_time_on_a_local_model():
    local = ImportRulesUseCase(ScriptedLLM(["{}"]), FakeExtractor(_doc()), segment_only=True)
    remote = ImportRulesUseCase(ScriptedLLM(["{}"]), FakeExtractor(_doc()))
    assert local._translation_concurrency == 1
    assert remote._translation_concurrency > 1


async def test_rules_stream_all_chunks_fail_emits_error(one_chunk, no_sleep):
    llm = ScriptedLLM([LLMProviderError("HTTP 500 panne")])
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc()))
    events = [e async for e in uc.stream(b"pdf")]
    assert events[-1]["type"] == "error"
    assert "échoué" in events[-1]["message"]


# --- import de campagne --------------------------------------------------------

_TREE = ('{"arcs":[{"name":"Acte I","description":"intro",'
         '"chapters":[{"name":"Ch1","scenes":[{"name":"Sc1"}]}]}],'
         '"npcs":[{"name":"Gandalf","description":"magicien"}]}')


async def test_campaign_execute_builds_tree_and_npcs(one_chunk):
    uc = ImportCampaignUseCase(ScriptedLLM([_TREE]), FakeExtractor(_doc()))
    result = await uc.execute(b"pdf")
    assert result.counts() == (1, 1, 1)
    assert result.arcs[0].name == "Acte I"
    assert result.arcs[0].chapters[0].scenes[0].name == "Sc1"
    assert [n.name for n in result.npcs] == ["Gandalf"]


async def test_campaign_stream_emits_done_with_serialized_tree(one_chunk):
    uc = ImportCampaignUseCase(ScriptedLLM([_TREE]), FakeExtractor(_doc()))
    events = [e async for e in uc.stream(b"pdf")]
    types = [e["type"] for e in events]
    assert types[0] == "extracting"
    assert types[1] == "start"
    assert "progress" in types
    done = events[-1]
    assert done["type"] == "done"
    assert done["arcs"][0]["name"] == "Acte I"
    assert done["arcs"][0]["chapters"][0]["scenes"][0]["name"] == "Sc1"
    assert done["npcs"] == [{"name": "Gandalf", "description": "magicien"}]


async def test_campaign_stream_all_fail_emits_error(one_chunk, no_sleep):
    uc = ImportCampaignUseCase(ScriptedLLM([LLMProviderError("502")]), FakeExtractor(_doc()))
    events = [e async for e in uc.stream(b"pdf")]
    assert events[-1]["type"] == "error"


class _RecordingLLM(ScriptedLLM):
    """ScriptedLLM qui garde les prompts reçus."""

    def __init__(self, responses: list) -> None:
        super().__init__(responses)
        self.prompts: list[str] = []

    async def generate(self, prompt: str, *, output_format=None, temperature=None) -> str:
        self.prompts.append(prompt)
        return await super().generate(prompt, output_format=output_format, temperature=temperature)


async def test_campaign_import_writes_in_the_interface_language_and_keeps_names():
    llm = _RecordingLLM([_TREE])
    uc = ImportCampaignUseCase(llm, FakeExtractor(_doc()))
    events = [e async for e in uc.stream(b"pdf", language="en")]
    assert events[-1]["type"] == "done"
    prompt = llm.prompts[0]
    assert "LANGUE DE SORTIE" in prompt
    assert "en anglais" in prompt
    assert "noms propres" in prompt
    assert '"Main adventure"' in prompt, "arc par défaut dans la langue de l'interface"


async def test_campaign_import_defaults_to_french():
    llm = _RecordingLLM([_TREE])
    await ImportCampaignUseCase(llm, FakeExtractor(_doc())).execute(b"pdf")
    assert "en français" in llm.prompts[0]
    assert '"Aventure principale"' in llm.prompts[0]


# --- mode segmentation (modèle local) : le texte n'est jamais perdu -------------------------

def _anchors(*pairs) -> str:
    import json as _json
    return _json.dumps({"sections": [{"titre": t, "debut": d} for t, d in pairs]})


async def test_local_import_keeps_the_text_of_a_chunk_the_model_could_not_split(monkeypatch, no_sleep):
    """Un petit modèle rend parfois des repères introuvables : 1 morceau sur 15 disparaissait."""
    chunks = ["AAA le combat se joue en tours.", "BBB suite du combat, sans repère.", "CCC la magie coûte du mana."]
    monkeypatch.setattr("app.application.import_rules.chunk_text", lambda *a, **k: chunks)
    llm = ContentLLM([
        ("Traduis ces titres", LLMProviderError("pas de traduction dans ce test")),
        ("AAA le combat", _anchors(("Combat", "AAA le combat"))),
        ("BBB suite", _anchors(("Combat", "un début qui n'est pas dans le texte"))),
        ("CCC la magie", _anchors(("Magie", "CCC la magie"))),
    ])
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc()), segment_only=True)
    events = [e async for e in uc.stream(b"pdf")]
    extracted = next(e for e in events if e["type"] == "extracted")
    # Le morceau sans repère suit la section précédente : rien n'est perdu.
    assert extracted["sections"] == {
        "Combat": "AAA le combat se joue en tours.\n\nBBB suite du combat, sans repère.",
        "Magie": "CCC la magie coûte du mana.",
    }
    assert sum(len(c) for c in extracted["sections"].values()) >= sum(len(c) for c in chunks)
    assert any(e["type"] == "status" and "gardé" in e["message"] for e in events)
    assert extracted["skipped"] == 0


async def test_local_import_puts_an_unsplit_first_chunk_under_the_general_rules(monkeypatch, no_sleep):
    monkeypatch.setattr("app.application.import_rules.chunk_text",
                        lambda *a, **k: ["AAA préambule illisible pour le modèle.", "BBB le combat."])
    llm = ContentLLM([
        ("Traduis ces titres", LLMProviderError("pas de traduction dans ce test")),
        ("AAA préambule", "je ne sais pas"),  # pas de JSON du tout
        ("BBB le combat", _anchors(("Combat", "BBB le combat"))),
    ])
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc()), segment_only=True)
    result = await uc.execute(b"pdf")
    assert result.sections == {"Règles générales": "AAA préambule illisible pour le modèle.",
                               "Combat": "BBB le combat."}


async def test_local_import_keeps_the_text_of_a_chunk_whose_call_failed(monkeypatch, no_sleep):
    monkeypatch.setattr("app.application.import_rules.chunk_text",
                        lambda *a, **k: ["AAA le combat.", "BBB la suite."])
    llm = ContentLLM([
        ("Traduis ces titres", LLMProviderError("pas de traduction dans ce test")),
        ("AAA le combat", _anchors(("Combat", "AAA le combat"))),
        ("BBB la suite", LLMProviderError("Ollama HTTP 500 : prediction aborted")),
    ])
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc()), segment_only=True)
    events = [e async for e in uc.stream(b"pdf")]
    extracted = next(e for e in events if e["type"] == "extracted")
    assert extracted["sections"] == {"Combat": "AAA le combat.\n\nBBB la suite."}
    # L'échec reste signalé : le MJ sait qu'un morceau n'a pas été découpé.
    assert any(e["type"] == "chunk_failed" for e in events)
    assert extracted["skipped"] == 1


async def test_local_import_still_fails_when_every_call_fails(one_chunk, no_sleep):
    llm = ScriptedLLM([LLMProviderError("Ollama injoignable")])
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc()), segment_only=True)
    events = [e async for e in uc.stream(b"pdf")]
    assert events[-1]["type"] == "error"
    assert all(e["type"] != "extracted" for e in events)


async def test_cloud_import_does_not_keep_the_raw_text_of_a_failed_chunk(monkeypatch, no_sleep):
    """Hors segmentation, le texte brut du PDF n'est pas une section : comportement inchangé."""
    monkeypatch.setattr("app.application.import_rules.chunk_text",
                        lambda *a, **k: ["AAA premier", "BBB second"])
    llm = ContentLLM([
        ("Traduis ces titres", '{"titles": {}}'),
        ("Traduis cet extrait", "spells"),
        ("AAA premier", LLMProviderError("HTTP 503 saturé")),
        ("BBB second", '{"Magie":"sorts"}'),
    ])
    events = [e async for e in ImportRulesUseCase(llm, FakeExtractor(_doc())).stream(b"pdf")]
    assert next(e for e in events if e["type"] == "extracted")["sections"] == {"Magie": "sorts"}


def test_combining_the_two_halves_keeps_unsplit_text_after_what_precedes_it():
    from app.application.import_rules import UNSORTED, _combine_sections, _SectionMerger
    combined = _combine_sections({"Combat": "a"}, {UNSORTED: "b", "Magie": "c"})
    assert combined == {"Combat": "a\n\nb", "Magie": "c"}
    merger = _SectionMerger()
    merger.add({"Combat": "a"})
    assert merger.add({UNSORTED: "suite"}) == ["Combat"]
    assert merger.result() == {"Combat": "a\n\nsuite"}


# --- découpage par la structure du PDF, sans IA ---------------------------------------------

def _structured_doc():
    """Livre de 3 pages : signets et gros titres, comme un PDF d'éditeur."""
    from app.domain.models import TextLine, TocEntry
    lines, toc = [], []
    for page, (title, text) in enumerate([("Combat", "Each round, you roll the dice and the heroes act."),
                                          ("Magic", "Casting a spell costs mana for the caster."),
                                          ("Rest", "A night of rest restores all the wounds.")]):
        lines += [TextLine(page, 0, title, 24.0), TextLine(page, 1, text, 10.0)]
        toc.append(TocEntry(level=1, title=title, page=page + 1))
    pages = [ExtractedPage(index=p, text=f"{lines[2 * p].text}\n{lines[2 * p + 1].text}", used_ocr=False)
             for p in range(3)]
    return ExtractedDocument(pages=pages, toc=toc, lines=lines)


class CountingLLM(ContentLLM):
    def __init__(self, rules: list) -> None:
        super().__init__(rules)
        self.prompts: list[str] = []

    async def generate(self, prompt: str, *, output_format=None, temperature=None) -> str:
        self.prompts.append(prompt)
        return await super().generate(prompt, output_format=output_format, temperature=temperature)


async def test_local_import_follows_the_structure_of_the_pdf_without_the_ai(no_sleep):
    llm = CountingLLM([("Traduis ces titres", LLMProviderError("pas de traduction dans ce test"))])
    uc = ImportRulesUseCase(llm, FakeExtractor(_structured_doc()), segment_only=True, structure_first=True)
    events = [e async for e in uc.stream(b"pdf")]
    extracted = next(e for e in events if e["type"] == "extracted")
    assert extracted["split_method"] == "bookmarks"
    assert extracted["sections"] == {
        "Combat": "Each round, you roll the dice and the heroes act.",
        "Magic": "Casting a spell costs mana for the caster.",
        "Rest": "A night of rest restores all the wounds.",
    }
    assert extracted["source_language"] == "en"
    # Aucun appel à l'IA pour découper : le seul prompt envoyé est celui de la traduction.
    assert all("Traduis" in prompt for prompt in llm.prompts)
    assert any(e["type"] == "status" and "table des matières du PDF" in e["message"]
               and "sans IA" in e["message"] for e in events)
    progress = next(e for e in events if e["type"] == "progress")
    assert progress["new_sections"] == ["Combat", "Magic", "Rest"]
    assert events[-1]["type"] == "done" and events[-1]["split_method"] == "bookmarks"


async def test_local_import_falls_back_on_the_ai_when_the_pdf_has_no_structure(monkeypatch, no_sleep):
    monkeypatch.setattr("app.application.import_rules.chunk_text", lambda *a, **k: ["AAA le combat."])
    llm = ContentLLM([
        ("Traduis ces titres", LLMProviderError("pas de traduction dans ce test")),
        ("AAA le combat", _anchors(("Combat", "AAA le combat"))),
    ])
    # Document sans lignes ni signets (scan, ou extracteur qui ne les fournit pas).
    uc = ImportRulesUseCase(llm, FakeExtractor(_doc()), segment_only=True, structure_first=True)
    events = [e async for e in uc.stream(b"pdf")]
    extracted = next(e for e in events if e["type"] == "extracted")
    assert extracted["split_method"] == "ai"
    assert extracted["sections"] == {"Combat": "AAA le combat."}


async def test_cloud_import_does_not_use_the_structure_unless_asked(one_chunk, no_sleep):
    llm = ContentLLM([
        ("Traduis ces titres", LLMProviderError("pas de traduction dans ce test")),
        ("chunk", '{"Combat":"réécrit par le modèle"}'),
    ])
    events = [e async for e in ImportRulesUseCase(llm, FakeExtractor(_structured_doc())).stream(b"pdf")]
    extracted = next(e for e in events if e["type"] == "extracted")
    assert extracted["split_method"] == "ai"
    assert extracted["sections"] == {"Combat": "réécrit par le modèle"}


async def test_execute_follows_the_structure_too(no_sleep):
    llm = ContentLLM([("Traduis ces titres", LLMProviderError("pas de traduction dans ce test"))])
    uc = ImportRulesUseCase(llm, FakeExtractor(_structured_doc()), segment_only=True, structure_first=True)
    result = await uc.execute(b"pdf")
    assert list(result.sections) == ["Combat", "Magic", "Rest"]


async def test_local_import_by_structure_survives_a_slow_translation(no_sleep):
    """Un signal de vie émis pendant la traduction faisait planter le chemin sans IA."""
    import asyncio

    class SlowTitles:
        async def generate(self, prompt: str, *, output_format=None, temperature=None) -> str:
            if "Traduis ces titres" in prompt:
                await asyncio.Event().wait()  # ne répond jamais : seuls des signaux de vie partent
            return "traduit"

    uc = ImportRulesUseCase(SlowTitles(), FakeExtractor(_structured_doc()), segment_only=True, structure_first=True)
    uc._heartbeat_seconds = 0.01
    seen: list[str] = []
    stream = uc.stream(b"pdf")
    async for event in stream:
        seen.append(event["type"])
        if seen.count("heartbeat") >= 2:
            break
    await stream.aclose()
    assert "extracted" in seen and seen.count("heartbeat") >= 2


def test_no_provider_ever_rewrites_the_text_of_the_book():
    """Les règles doivent correspondre au PDF : structure d'abord, sinon l'IA ne fait que
    repérer les frontières — en local comme avec un fournisseur cloud."""
    from app.api.deps import get_import_rules_use_case
    from app.core.config import Settings

    for provider in ("ollama", "mistral", "gemini", "openrouter"):
        settings = Settings(_env_file=None, llm_provider=provider)
        uc = get_import_rules_use_case(ScriptedLLM(["{}"]), settings)
        assert uc._structure_first is True
        assert uc._segment_only is True



# --- import de campagne par la structure du livre ---------------------------------------------

def _campaign_doc(language: str = "fr"):
    """Petit livre de campagne : 2 aventures, 3 scènes, signets et gros titres."""
    from app.domain.models import TextLine, TocEntry
    if language == "fr":
        book = [("L'aventure", [("La foire", "Le marchand Aldric vend des reliques volées dans la foire du village. " * 4),
                                ("La crypte", "Sous l'autel, la crypte abrite le spectre de Dame Ysolde et ses gardes. " * 4)]),
                ("Épilogue", [("Le retour", "Les héros rentrent au village avec la relique et le maire les récompense. " * 4)])]
    else:
        book = [("The Adventure", [("The Fair", "The merchant Aldric sells stolen relics at the fair of the village for you. " * 4),
                                   ("The Crypt", "Under the altar, the crypt is the home of the ghost of Lady Ysolde and of the guards. " * 4)]),
                ("Epilogue", [("The Return", "The heroes are back in the village with the relic and the mayor rewards you. " * 4)])]
    lines, toc, pages = [], [], []
    for page, (chapter, scenes) in enumerate(book):
        toc.append(TocEntry(level=1, title=chapter, page=page + 1))
        lines.append(TextLine(page, 0, chapter, 24.0))
        for block, (title, text) in enumerate(scenes, start=1):
            toc.append(TocEntry(level=2, title=title, page=page + 1))
            lines += [TextLine(page, 2 * block, title, 16.0), TextLine(page, 2 * block + 1, text.strip(), 10.0)]
        pages.append(ExtractedPage(index=page, text="texte", used_ocr=False))
    return ExtractedDocument(pages=pages, toc=toc, lines=lines)


class AidsLLM:
    """Répond aux demandes d'aides et de traduction ; garde les prompts reçus."""

    def __init__(self, aids: object, translate=str.upper) -> None:
        self._aids = aids
        self._translate = translate
        self.prompts: list[str] = []

    async def generate(self, prompt: str, *, output_format=None, temperature=None) -> str:
        self.prompts.append(prompt)
        if "SYNOPSIS" in prompt:
            if isinstance(self._aids, Exception):
                raise self._aids
            return self._aids
        if "Traduis cet extrait" in prompt:
            if self._translate is None:
                raise LLMProviderError("HTTP 503 saturé")
            return self._translate(prompt.split("Extrait :\n", 1)[1])
        raise AssertionError(f"prompt inattendu : {prompt[:60]!r}")


_AIDS = ('{"scenes": [{"n": 1, "synopsis": "Aldric écoule des reliques volées."}, {"n": 2, "synopsis": ""},'
         ' {"n": 3, "synopsis": "Retour au village."}, {"n": 9, "synopsis": "hors lot"}],'
         ' "npcs": [{"name": "Aldric", "description": "Marchand receleur."},'
         ' {"name": "Gandalf", "description": "Absent du livre."}, {"name": "Dame Ysolde"}]}')
_NO_AIDS = '{"scenes": [], "npcs": []}'


async def test_campaign_import_keeps_the_text_of_the_book_and_adds_only_aids(no_sleep):
    llm = AidsLLM(_AIDS)
    uc = ImportCampaignUseCase(llm, FakeExtractor(_campaign_doc()), structure_first=True)
    events = [e async for e in uc.stream(b"pdf", language="fr")]
    done = events[-1]
    assert done["type"] == "done" and done["split_method"] == "bookmarks"
    chapters = done["arcs"][0]["chapters"]
    assert [(c["name"], [s["name"] for s in c["scenes"]]) for c in chapters] == [
        ("L'aventure", ["La foire", "La crypte"]), ("Épilogue", ["Le retour"])]
    fair, crypt = chapters[0]["scenes"]
    # Le texte de la scène est celui du livre, mot pour mot.
    assert fair["gm_notes"] == ("Le marchand Aldric vend des reliques volées dans la foire du village. " * 4).strip()
    # Le synopsis vient de l'IA ; une scène sans synopsis garde le début de son texte.
    assert fair["description"] == "Aldric écoule des reliques volées."
    assert crypt["description"].startswith("Sous l'autel, la crypte abrite le spectre")
    # PNJ : seuls ceux dont le nom figure dans le texte sont gardés.
    assert done["npcs"] == [{"name": "Aldric", "description": "Marchand receleur."},
                            {"name": "Dame Ysolde", "description": ""}]
    # Livre déjà dans la langue de l'interface : aucune traduction.
    assert done["source_language"] == "fr" and done["untranslated"] == 0
    assert all("Traduis" not in p for p in llm.prompts)
    assert any(e["type"] == "status" and "sans IA" in e["message"] for e in events)


async def test_campaign_import_hands_over_the_tree_before_the_ai_passes(no_sleep):
    uc = ImportCampaignUseCase(AidsLLM(_AIDS), FakeExtractor(_campaign_doc()), structure_first=True)
    events = [e async for e in uc.stream(b"pdf", language="fr")]
    types = [e["type"] for e in events]
    extracted = events[types.index("extracted")]
    assert len(extracted["arcs"][0]["chapters"]) == 2 and extracted["npcs"] == []
    assert types.index("extracted") < types.index("done")
    progress = [e for e in events if e["type"] == "progress"]
    assert (progress[0]["current"], progress[0]["scene_count"], progress[-1]["npc_count"]) == (0, 3, 2)


async def test_campaign_import_survives_a_failure_of_the_aids(no_sleep):
    uc = ImportCampaignUseCase(AidsLLM(LLMProviderError("HTTP 503 saturé")), FakeExtractor(_campaign_doc()),
                               structure_first=True)
    events = [e async for e in uc.stream(b"pdf", language="fr")]
    done = events[-1]
    assert done["type"] == "done" and done["skipped"] == 1 and done["npcs"] == []
    assert any(e["type"] == "chunk_failed" for e in events)
    # Sans aides, le synopsis est le début du texte : la campagne est entière.
    scene = done["arcs"][0]["chapters"][0]["scenes"][0]
    assert scene["description"].startswith("Le marchand Aldric vend des reliques volées")
    assert scene["gm_notes"]


async def test_campaign_import_translates_a_book_in_another_language(no_sleep):
    llm = AidsLLM(_NO_AIDS)
    uc = ImportCampaignUseCase(llm, FakeExtractor(_campaign_doc("en")), structure_first=True)
    events = [e async for e in uc.stream(b"pdf", language="fr")]
    done = events[-1]
    assert done["source_language"] == "en" and done["untranslated"] == 0
    chapters = done["arcs"][0]["chapters"]
    # Les noms restent ceux du livre ; le texte de chaque scène est traduit en entier.
    assert [s["name"] for s in chapters[0]["scenes"]] == ["The Fair", "The Crypt"]
    assert chapters[0]["scenes"][0]["gm_notes"].startswith("THE MERCHANT ALDRIC SELLS STOLEN RELICS")
    assert any(e["type"] == "status" and e["message"].startswith("Traduction (français) : 3/3") for e in events)
    assert sum(1 for p in llm.prompts if "Traduis cet extrait" in p) == 3
    assert all("Traduis ces titres" not in p for p in llm.prompts)


async def test_campaign_import_keeps_the_book_text_when_the_translation_fails(no_sleep):
    llm = AidsLLM(_NO_AIDS, translate=None)
    uc = ImportCampaignUseCase(llm, FakeExtractor(_campaign_doc("en")), structure_first=True)
    events = [e async for e in uc.stream(b"pdf", language="fr")]
    done = events[-1]
    assert done["type"] == "done" and done["untranslated"] == 3
    assert done["arcs"][0]["chapters"][0]["scenes"][0]["gm_notes"].startswith("The merchant Aldric sells")
    assert any(e["type"] == "status" and "impossible" in e["message"] for e in events)


async def test_campaign_translation_stops_when_its_time_is_up(no_sleep):
    llm = AidsLLM(_NO_AIDS)
    uc = ImportCampaignUseCase(llm, FakeExtractor(_campaign_doc("en")), structure_first=True)
    assert uc._translation_budget_seconds == 3 * 60 * 60
    uc._translation_budget_seconds = 0
    events = [e async for e in uc.stream(b"pdf", language="fr")]
    done = events[-1]
    # Rien n'a pu être traduit dans le temps imparti : la campagne garde le texte du livre.
    assert done["type"] == "done" and done["untranslated"] == 3
    assert done["arcs"][0]["chapters"][0]["scenes"][0]["gm_notes"].startswith("The merchant Aldric sells")


async def test_campaign_import_stops_the_aids_when_time_is_up(no_sleep):
    llm = AidsLLM(_AIDS)
    uc = ImportCampaignUseCase(llm, FakeExtractor(_campaign_doc()), structure_first=True)
    uc._aids_budget_seconds = 0
    events = [e async for e in uc.stream(b"pdf", language="fr")]
    assert events[-1]["type"] == "done" and llm.prompts == []
    assert any(e["type"] == "status" and "Temps imparti" in e["message"] for e in events)


async def test_campaign_import_falls_back_on_the_ai_without_structure(one_chunk, no_sleep):
    uc = ImportCampaignUseCase(ScriptedLLM([_TREE]), FakeExtractor(_doc()), structure_first=True)
    events = [e async for e in uc.stream(b"pdf")]
    done = events[-1]
    assert done["type"] == "done" and "split_method" not in done
    assert done["arcs"][0]["name"] == "Acte I"


async def test_campaign_execute_follows_the_structure_too(no_sleep):
    uc = ImportCampaignUseCase(AidsLLM(_AIDS), FakeExtractor(_campaign_doc()), structure_first=True)
    result = await uc.execute(b"pdf", language="fr")
    assert [c.name for c in result.arcs[0].chapters] == ["L'aventure", "Épilogue"]
    assert result.arcs[0].chapters[0].scenes[0].description == "Aldric écoule des reliques volées."
    assert [n.name for n in result.npcs] == ["Aldric", "Dame Ysolde"]


def test_campaign_npcs_are_named_characters_listed_once():
    from app.application.import_campaign import _apply_aids

    scene = {"name": "Le temple", "gm_notes": "Arumvel the Wicked attend avec un ogre. Jylagura veille.", "rooms": []}
    npcs: dict[str, dict] = {}
    _apply_aids([(0, scene)], {"scenes": [], "npcs": [
        {"name": "Arumvel", "description": "Un acolyte possédé par le démon."},
        {"name": "ogre", "description": "Une brute."},
        {"name": "Arumvel the Wicked", "description": "Possédé."},
        {"name": "Jylagura", "description": "Garde."},
    ]}, npcs)
    assert list(npcs.values()) == [
        {"name": "Arumvel the Wicked", "description": "Un acolyte possédé par le démon."},
        {"name": "Jylagura", "description": "Garde."}]
    # Le même personnage revu dans un autre lot ne fait pas une seconde fiche.
    _apply_aids([(0, scene)], {"npcs": [{"name": "Arumvel", "description": "x"}]}, npcs)
    assert len(npcs) == 2


def test_campaign_npcs_ignore_titles_hyphens_and_stat_block_names():
    from app.application.import_campaign import _apply_aids

    scene = {"name": "Sanctepierre", "rooms": [], "gm_notes": (
        "Dame Cynaëlle de Tyrmallan reçoit le capitaine Dranand. Maître Domin et Finnlor Trois-Doigts "
        "(Finnlor Troisdoigts sur l'enseigne) se méfient de Dranand. ZOMBIE SARGASSIEN : NC 1.")}
    npcs: dict[str, dict] = {}
    _apply_aids([(0, scene)], {"npcs": [
        {"name": "dame Cynaëlle"}, {"name": "Cynaëlle de Tyrmallan"}, {"name": "capitaine Dranand"},
        {"name": "Dranand"}, {"name": "Maître Domin"}, {"name": "Domin"}, {"name": "Finnlor Trois-Doigts"},
        {"name": "Finnlor Troisdoigts"}, {"name": "ZOMBIE SARGASSIEN"},
    ]}, npcs)
    assert [n["name"] for n in npcs.values()] == [
        "Cynaëlle de Tyrmallan", "capitaine Dranand", "Maître Domin", "Finnlor Trois-Doigts"]


def test_campaign_npcs_are_individuals_not_groups():
    from app.application.import_campaign import _apply_aids

    scene = {"name": "Calice", "rooms": [], "gm_notes": (
        "Les Talïns et les Vanams vivent sur la Couronne. Les Capeorns et La Main se disputent le port. Céles, de l'Ordre "
        "déchu, veille. Rump family owns the manor; Guards watch the door. King RatII rules the nest. "
        "Arvell/Alezzandro ment sur son nom. Brand est un prêtre nain.")}
    npcs: dict[str, dict] = {}
    _apply_aids([(0, scene)], {"npcs": [
        {"name": "Talïns", "description": "Ce sont les habitants qui vivent sur la Couronne."},
        {"name": "Vanams", "description": "Ce groupe est le seul à profiter du labeur des gratteux."},
        {"name": "Les Capeorns", "description": "Un clan criminel familial."},
        {"name": "La Main", "description": "C'est une guilde d'assassins qui est également une secte."},
        {"name": "Ordre déchu", "description": "Anciens gardiens."},
        {"name": "Rump family", "description": "Owners of the manor."},
        {"name": "Guards", "description": "They are guards posted at the door."},
        {"name": "Céles", "description": "Il fut un membre très actif de l'Ordre déchu."},
        {"name": "King RatII", "description": "Il est le maître de la faction de rats."},
        {"name": "Arvell/Alezzandro", "description": "Un passager."},
        {"name": "Alezzandro", "description": "Un passager qui voyage sous un faux nom."},
        {"name": "Brand", "description": "C'est un prêtre nain de Thor."},
    ]}, npcs)
    assert [n["name"] for n in npcs.values()] == ["Céles", "King Rat", "Arvell/Alezzandro", "Brand"]
    assert npcs["arvell alezzandro"]["description"] == "Un passager qui voyage sous un faux nom."


def test_generic_creatures_are_told_from_named_characters_by_the_way_the_book_writes_them():
    from app.application.import_campaign import _is_generic

    book = ("A wraith sits in a great leather chair. Wraith. Medium undead. The pirates are led by Key, who holds "
            "the key of the vault. Nine ghouls wait below with a giant rat. Giant rat. Small beast. "
            "Le vieux Paltuis le mage vit ici ; on y croise Dodi la pieuvre. Ruang the Ripper sleeps in B12.")
    assert _is_generic("Wraith", book) and _is_generic("Giant rat", book) and _is_generic("Nine ghouls", book)
    assert _is_generic("3 gobelins", book)
    # « Key » est aussi un nom commun, mais le livre l'écrit avec une majuscule en cours de phrase.
    assert not _is_generic("Key", book)
    assert not _is_generic("Paltuis le mage", book) and not _is_generic("Dodi la pieuvre", book)
    assert not _is_generic("Ruang the Ripper", book) and not _is_generic("Brand", book)


def test_a_unique_role_without_a_name_is_still_a_character():
    from app.application.import_campaign import _is_generic

    book = ("La commandante garde la clé du Dédale. Les PJ préviennent la commandante, qui fait ouvrir le "
            "cercueil. Plus tard, la commandante les convoque. Un spectre surgit ; le spectre attaque, puis "
            "deux spectres le rejoignent. L’aubergiste se méfie, mais l’aubergiste parle volontiers. "
            "The innkeeper pours ale and the innkeeper listens. A ghost appears; the ghost wails, the ghost flees.")
    # Toujours « la commandante », jamais « une commandante » ni au pluriel : un personnage.
    assert not _is_generic("La commandante", book) and not _is_generic("Commandante", book)
    assert not _is_generic("L’aubergiste", book) and not _is_generic("Innkeeper", book)
    # « un spectre », « deux spectres », « a ghost » : une créature parmi d'autres.
    assert _is_generic("Spectre", book) and _is_generic("Le spectre", book) and _is_generic("Ghost", book)
    # Cité une seule fois avec l'article défini : pas assez pour en faire un personnage.
    assert _is_generic("Cercueil", book)


def test_scenes_about_the_book_itself_are_recognized():
    from app.application.import_campaign import _is_about_the_book

    def scene(name, notes):
        return {"name": name, "gm_notes": notes, "rooms": []}

    assert _is_about_the_book(scene("A note from Bill Webb on Tegel Manor", "That little kid was me."))
    assert _is_about_the_book(scene("Introduction › Avant-propos", "Bienvenue."))
    assert _is_about_the_book(scene("Overview", "First published in 1977, Tegel Manor is the oldest adventure."))
    assert _is_about_the_book(scene("Historique", "Ce module a été financé sur Kickstarter en 2019."))
    # Une année seule, ou un mot d'édition seul, ne suffit pas ; une date du monde de jeu non plus.
    assert not _is_about_the_book(scene("Le journal", "Le journal, publié par la guilde, date de l'an 1372."))
    assert not _is_about_the_book(scene("La crypte", "En 1985, le professeur disparut dans la crypte."))
    assert not _is_about_the_book(scene("How the Demon Rose", "Arumvel touched the jar."))


async def test_real_people_named_only_in_the_preface_are_not_npcs(no_sleep):
    """« Bill Webb » n'est cité que dans la préface ; « Aldric » y est cité aussi, mais on le croise
    dans l'aventure."""
    from app.domain.models import TextLine, TocEntry
    doc = _campaign_doc()
    page = doc.page_count
    preface = ("Publié pour la première fois en 1977 par Bill Webb, ce module doit beaucoup à ses joueurs. "
               "Le marchand Aldric est né à sa table. ") * 3
    doc.toc.insert(0, TocEntry(level=1, title="Préface", page=page + 1))
    doc.lines.extend([TextLine(page, 0, "Préface", 24.0), TextLine(page, 1, preface.strip(), 10.0)])
    doc.pages.append(ExtractedPage(index=page, text="texte", used_ocr=False))
    aids = ('{"scenes": [], "npcs": [{"name": "Bill Webb", "description": "Auteur du module."},'
            ' {"name": "Aldric", "description": "Marchand receleur."}]}')
    uc = ImportCampaignUseCase(AidsLLM(aids), FakeExtractor(doc), structure_first=True)
    done = [e async for e in uc.stream(b"pdf", language="fr")][-1]
    assert any(scene["name"] == "Préface" for arc in done["arcs"] for ch in arc["chapters"] for scene in ch["scenes"])
    assert [n["name"] for n in done["npcs"]] == ["Aldric"]


async def test_campaign_import_leaves_generic_creatures_out_of_the_npcs(no_sleep):
    aids = ('{"scenes": [], "npcs": [{"name": "Aldric", "description": "Marchand receleur."},'
            ' {"name": "Reliques", "description": "Objets."}, {"name": "La Dame Ysolde", "description": "Spectre."},'
            ' {"name": "Dame Ysolde", "description": "Le spectre de la crypte, gardé par ses fidèles."}]}')
    uc = ImportCampaignUseCase(AidsLLM(aids), FakeExtractor(_campaign_doc()), structure_first=True)
    done = [e async for e in uc.stream(b"pdf", language="fr")][-1]
    # « reliques » est un nom commun du livre ; « La Dame Ysolde » n'y figure pas sous cette forme.
    assert done["npcs"] == [{"name": "Aldric", "description": "Marchand receleur."},
                            {"name": "Dame Ysolde", "description": "Le spectre de la crypte, gardé par ses fidèles."}]


async def test_campaign_appendices_get_no_aids_from_the_ai(no_sleep):
    """Le bestiaire en annexe : ni synopsis rédigé, ni PNJ — mais traduit comme le reste."""
    from app.domain.models import TextLine, TocEntry
    doc = _campaign_doc()
    page = doc.page_count
    profile = "Le spectre Vorlak est une créature mort-vivante qui hante la crypte et draine la vie. " * 4
    doc.toc.append(TocEntry(level=1, title="Annexe : Créatures", page=page + 1))
    doc.toc.append(TocEntry(level=2, title="Spectre", page=page + 1))
    doc.lines.extend([TextLine(page, 0, "Annexe : Créatures", 24.0), TextLine(page, 1, "Spectre", 16.0),
                      TextLine(page, 2, profile.strip(), 10.0)])
    doc.pages.append(ExtractedPage(index=page, text="texte", used_ocr=False))
    llm = AidsLLM(_AIDS.replace('"Dame Ysolde"}', '"Dame Ysolde"}, {"name": "Vorlak", "description": "Spectre."}'))
    uc = ImportCampaignUseCase(llm, FakeExtractor(doc), structure_first=True)
    done = [e async for e in uc.stream(b"pdf", language="fr")][-1]
    assert [(arc["name"], arc["type"]) for arc in done["arcs"]] == [("Aventure principale", "LINEAR"), ("Annexes", "HUB")]
    appendix = done["arcs"][1]["chapters"][0]["scenes"][0]
    assert appendix["name"] == "Spectre" and appendix["gm_notes"] == profile.strip()
    # Le texte de l'annexe n'est pas montré au modèle : il n'en tire ni synopsis ni PNJ.
    assert all("Vorlak" not in prompt for prompt in llm.prompts)
    assert [n["name"] for n in done["npcs"]] == ["Aldric", "Dame Ysolde"]


def test_the_model_sees_the_list_of_rooms_of_an_explorable_place_first():
    from app.application.import_campaign import _aid_text

    dungeon = {"name": "Crypte", "gm_notes": "Conclusion.", "rooms": [
        {"name": "1. Entrée", "description": "Une grille."}, {"name": "2. Tombeau", "description": "Un roi."}]}
    text = _aid_text(dungeon, 10_000)
    assert text.startswith("[Lieu explorable, 2 pièce(s) : 1. Entrée; 2. Tombeau]\n\nConclusion.\n\n1. Entrée\nUne grille.")
    assert _aid_text({"name": "Route", "gm_notes": "Une route.", "rooms": []}, 10_000) == "Une route."


def test_campaign_rooms_are_translated_and_put_back_in_place():
    from app.application.import_campaign import _apply_translation, _translation_units

    scenes = [{"name": "Crypt", "gm_notes": "Notes.", "rooms": [
                  {"name": "1. Gate", "description": "A gate.", "enemies": "", "loot": ""},
                  {"name": "2. Empty", "description": " ", "enemies": "", "loot": ""}]},
              {"name": "Road", "gm_notes": "", "rooms": []}]
    units, labels = _translation_units(scenes)
    assert units == {"s0": "Notes.", "s0r0": "A gate."}
    assert labels == {"s0": "Crypt", "s0r0": "Crypt › 1. Gate"}
    _apply_translation(scenes, {"s0r0": "Une grille."})
    assert scenes[0]["gm_notes"] == "Notes." and scenes[0]["rooms"][0]["description"] == "Une grille."


def test_campaign_aids_are_asked_by_batches_in_the_order_of_the_book():
    from app.application.import_campaign import _aid_batches

    scenes = [{"name": f"Scène {i}", "gm_notes": "x" * 3_000, "rooms": []} for i in range(5)]
    batches = _aid_batches(scenes, 8_000)
    assert [[index for index, _ in batch] for batch in batches] == [[0, 1], [2, 3], [4]]
    # Une scène très longue est bornée pour les aides : elle ne fait pas déborder le lot.
    assert len(_aid_batches([{"name": "Longue", "gm_notes": "x" * 50_000, "rooms": []}], 8_000)) == 1
    assert len(_aid_batches([{"name": f"S{i}", "gm_notes": "x", "rooms": []} for i in range(30)], 8_000)) == 3


def test_campaign_import_uses_the_structure_and_one_call_at_a_time_locally():
    from app.api.deps import get_import_campaign_use_case
    from app.core.config import Settings

    local = get_import_campaign_use_case(ScriptedLLM(["{}"]), Settings(_env_file=None, llm_provider="ollama"))
    cloud = get_import_campaign_use_case(ScriptedLLM(["{}"]), Settings(_env_file=None, llm_provider="mistral"))
    assert local._structure_first and cloud._structure_first
    assert local._map_concurrency == 1 and local._translation_concurrency == 1
    assert cloud._map_concurrency > 1 and cloud._translation_concurrency > 1
