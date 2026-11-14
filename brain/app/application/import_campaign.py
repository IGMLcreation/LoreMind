"""Use case : import d'un PDF de campagne → arbre arc → chapitre → scène.

Couche APPLICATION. Même chaîne que l'import de règles (extraction + OCR +
chunking + map-reduce) mais la cible est une ARBORESCENCE narrative :
  - MAP    : chaque morceau → un sous-arbre {arcs:[{chapters:[{scenes}]}]}
  - REDUCE : fusion par NOM à chaque niveau (un chapitre coupé entre 2 morceaux
             est recollé ; ses scènes s'accumulent).

PROPOSITION non persistée : le Core crée les entités seulement après revue.
"""
from __future__ import annotations

import asyncio
import logging
import re
import unicodedata

from app.application.campaign_structure import all_scenes, campaign_from_outline, counts, played_scenes
from app.application.chunking import chunk_text, split_in_half
from app.application.import_status import (
    notify_status,
    reset_status_queue,
    set_status_queue,
)
from app.application.llm_json import load_json_object, looks_like_truncated_json
from app.application.llm_retry import generate_with_retry
from app.application.pdf_structure import BOOKMARKS, NONE, book_outline
from app.application.prompts import import_campaign as prompts
from app.application.rules_translation import (
    DEFAULT_CONCURRENCY,
    LANGUAGES,
    RulesTranslator,
    detect_language,
    translate_sections,
)
from app.application.streaming import HEARTBEAT_INTERVAL_SECONDS, with_heartbeat
from app.core.language import language_name

# Repli anti-troncature : si la sortie d'un morceau est coupée, on le retraite en
# 2 moitiés. Borné en profondeur (3 niveaux => jusqu'à 8 sous-blocs).
_MAX_SPLIT_DEPTH = 3
from app.domain.models import (
    ArcProposal,
    CampaignImportResult,
    ChapterProposal,
    NpcImportProposal,
    RoomProposal,
    SceneProposal,
)
from app.domain.ports import (
    LLMGenerationTimeout,
    LLMProvider,
    LLMProviderError,
    PdfTextExtractor,
)

logger = logging.getLogger(__name__)

# Très basse : structuration = recopie/réorganisation fidèle, pas de créativité.
# Plus la valeur est haute, plus le modèle "brode" (invente du contenu absent).
_TEMPERATURE = 0.1

# Morceaux PLUS GROS que pour les règles : l'IA voit une quête/un chapitre entier
# d'un coup et le structure de façon cohérente (1 scène par lieu) au lieu de le
# fragmenter en dizaines de scènes. Adapté aux providers à grand contexte (1min.ai).
_CHUNK_TARGET_TOKENS = 10000
# Import par la structure du livre : conversion approchée tokens → caractères pour la taille
# d'un lot d'aides, nombre de scènes par lot, longueur d'un synopsis, durée accordée aux aides.
_CHARS_PER_TOKEN = 3
_MAX_SCENES_PER_BATCH = 12
_MAX_SYNOPSIS_CHARS = 400
_ROOM_LIST_CHARS = 600
AIDS_BUDGET_SECONDS = 30 * 60
# Durée accordée à la traduction d'une campagne. Plus longue que pour des règles : un livre de
# 200 pages compte des centaines de textes (50 minutes mesurées avec un petit modèle local sur
# une carte rapide), et une campagne à moitié traduite sert peu. Reste sous la durée maximale
# d'un import côté Core (4 heures).
TRANSLATION_BUDGET_SECONDS = 3 * 60 * 60
# Échantillon de texte utilisé pour reconnaître la langue du livre.
_DETECT_CHARS = 20_000
# Réponse attendue pour les aides : un synopsis par scène (repérée par son numéro), des PNJ.
_AIDS_SCHEMA: dict = {
    "type": "object",
    "properties": {
        "scenes": {"type": "array", "items": {
            "type": "object",
            "properties": {"n": {"type": "integer"}, "synopsis": {"type": "string"}},
            "required": ["n", "synopsis"]}},
        "npcs": {"type": "array", "items": {
            "type": "object",
            "properties": {"name": {"type": "string"}, "description": {"type": "string"}},
            "required": ["name"]}},
    },
    "required": ["scenes"],
}

# Schéma de l'arbre attendu, passé aux providers à sorties structurées (Ollama
# contraint la grammaire : un modèle local ne PEUT plus produire de clés
# inventées, d'objets bavards type "thought" ni de texte hors JSON). Les
# adapters cloud le traduisent en mode JSON natif. Seuls les "name" sont
# requis : le _TreeMerger tolère déjà tous les champs absents.
_TREE_SCHEMA: dict = {
    "type": "object",
    "properties": {
        "arcs": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "name": {"type": "string"},
                    "description": {"type": "string"},
                    "type": {"type": "string", "enum": ["LINEAR", "HUB"]},
                    "chapters": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "name": {"type": "string"},
                                "description": {"type": "string"},
                                "scenes": {
                                    "type": "array",
                                    "items": {
                                        "type": "object",
                                        "properties": {
                                            "name": {"type": "string"},
                                            "description": {"type": "string"},
                                            "player_narration": {"type": "string"},
                                            "gm_notes": {"type": "string"},
                                            "rooms": {
                                                "type": "array",
                                                "items": {
                                                    "type": "object",
                                                    "properties": {
                                                        "name": {"type": "string"},
                                                        "description": {"type": "string"},
                                                        "enemies": {"type": "string"},
                                                        "loot": {"type": "string"},
                                                    },
                                                    "required": ["name"],
                                                    "additionalProperties": False,
                                                },
                                            },
                                        },
                                        "required": ["name"],
                                        "additionalProperties": False,
                                    },
                                },
                            },
                            "required": ["name"],
                            "additionalProperties": False,
                        },
                    },
                },
                "required": ["name"],
                "additionalProperties": False,
            },
        },
        "npcs": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "name": {"type": "string"},
                    "description": {"type": "string"},
                },
                "required": ["name"],
                "additionalProperties": False,
            },
        },
    },
    "required": ["arcs"],
    "additionalProperties": False,
}

# Garde-fou prompt : une TOC de gros livre peut compter des centaines d'entrées
# (sous-sous-sections). On la limite aux niveaux hauts et à un nombre raisonnable.
_TOC_MAX_LEVEL = 2
_TOC_MAX_ENTRIES = 80


def _format_toc(toc) -> str:
    """Formate la TOC du PDF en liste indentée, bornée (niveaux hauts d'abord)."""
    entries = [e for e in toc if e.level <= _TOC_MAX_LEVEL][:_TOC_MAX_ENTRIES]
    if not entries:
        return ""
    return "\n".join(f"{'  ' * (e.level - 1)}- {e.title} (p. {e.page})" for e in entries)


class _TreeMerger:
    """Fusionne les sous-arbres des morceaux en un seul arbre, ordre préservé.

    Clés insensibles à la casse à chaque niveau (nom d'arc / chapitre / scène).
    Description : la première non-vide rencontrée l'emporte (les morceaux suivants
    ne l'écrasent pas).
    """

    def __init__(self) -> None:
        # arc_key -> {"name", "description", "chapters": {chap_key -> {...}}}
        self._arcs: dict[str, dict] = {}
        # npc_key (nom en minuscules) -> {"name", "description"}
        self._npcs: dict[str, dict] = {}

    def add(self, arcs_json: list[dict]) -> None:
        for arc in arcs_json or []:
            name = str(arc.get("name", "")).strip()
            if not name:
                continue
            a = self._arcs.setdefault(
                name.lower(), {"name": name, "description": "", "type": "LINEAR", "chapters": {}})
            self._fill_desc(a, arc)
            # Type d'arc : HUB l'emporte si un seul morceau le signale (propriété globale
            # souvent énoncée une fois, dans l'intro du livre).
            if str(arc.get("type", "")).strip().upper() == "HUB":
                a["type"] = "HUB"
            for chap in arc.get("chapters", []) or []:
                cname = str(chap.get("name", "")).strip()
                if not cname:
                    continue
                c = a["chapters"].setdefault(cname.lower(), {"name": cname, "description": "", "scenes": {}})
                self._fill_desc(c, chap)
                for sc in chap.get("scenes", []) or []:
                    sname = str(sc.get("name", "")).strip()
                    if not sname:
                        continue
                    s = c["scenes"].setdefault(
                        sname.lower(),
                        {"name": sname, "description": "", "player_narration": "",
                         "gm_notes": "", "rooms": {}})
                    self._fill_desc(s, sc)
                    # Narration/notes : CONCATÉNATION (pas premier-gagne) — une
                    # scène coupée entre deux morceaux apporte la suite de son
                    # contenu dans le morceau suivant ; la jeter perdrait la
                    # moitié du donjon. Le doublon exact (overlap) est filtré.
                    self._append_field(s, sc, "player_narration")
                    self._append_field(s, sc, "gm_notes")
                    for rm in sc.get("rooms", []) or []:
                        rname = str(rm.get("name", "")).strip()
                        if not rname:
                            continue
                        r = s["rooms"].setdefault(
                            rname.lower(),
                            {"name": rname, "description": "", "enemies": "", "loot": ""})
                        self._fill_desc(r, rm)
                        self._fill_field(r, rm, "enemies")
                        self._fill_field(r, rm, "loot")

    def add_npcs(self, npcs_json: list[dict]) -> None:
        """Accumule les PNJ détectés. Un PNJ revu dans un autre morceau garde la
        description la plus COMPLÈTE (la plus longue) — un PNJ récurrent est
        souvent décrit en détail une seule fois."""
        for npc in npcs_json or []:
            name = str(npc.get("name", "")).strip()
            if not name:
                continue
            desc = str(npc.get("description") or "").strip()
            entry = self._npcs.setdefault(name.lower(), {"name": name, "description": ""})
            if len(desc) > len(entry["description"]):
                entry["description"] = desc

    def npcs(self) -> list[NpcImportProposal]:
        return [NpcImportProposal(n["name"], n["description"]) for n in self._npcs.values()]

    @staticmethod
    def _fill_desc(node: dict, src: dict) -> None:
        if not node["description"]:
            node["description"] = str(src.get("description") or "").strip()

    @staticmethod
    def _fill_field(node: dict, src: dict, field_name: str) -> None:
        if not node[field_name]:
            node[field_name] = str(src.get(field_name) or "").strip()

    @staticmethod
    def _append_field(node: dict, src: dict, field_name: str) -> None:
        """Accumule la valeur de `src` à la suite de l'existante (scène coupée
        entre deux morceaux). Ignore le vide et le contenu déjà présent (un
        morceau redondant — relecture d'overlap — ne duplique rien)."""
        new = str(src.get(field_name) or "").strip()
        if not new:
            return
        current = node[field_name]
        if not current:
            node[field_name] = new
        elif new not in current and current not in new:
            node[field_name] = current + "\n\n" + new
        elif current in new:
            # Le nouveau contenu ENGLOBE l'ancien (version plus complète) → on le prend.
            node[field_name] = new

    def result(self) -> list[ArcProposal]:
        arcs: list[ArcProposal] = []
        for a in self._arcs.values():
            chapters: list[ChapterProposal] = []
            for c in a["chapters"].values():
                scenes: list[SceneProposal] = []
                for s in c["scenes"].values():
                    rooms = [
                        RoomProposal(r["name"], r["description"], r["enemies"], r["loot"])
                        for r in s["rooms"].values()
                    ]
                    scenes.append(SceneProposal(
                        s["name"], s["description"], s["player_narration"], s["gm_notes"], rooms))
                chapters.append(ChapterProposal(c["name"], c["description"], scenes))
            arcs.append(ArcProposal(a["name"], a["description"], a["type"], chapters))
        return arcs

    def counts(self) -> tuple[int, int, int]:
        arcs = len(self._arcs)
        chapters = sum(len(a["chapters"]) for a in self._arcs.values())
        scenes = sum(len(c["scenes"]) for a in self._arcs.values() for c in a["chapters"].values())
        return arcs, chapters, scenes

    # --- Consolidation : fusion des quasi-doublons détectés par le LLM ---------

    def skeleton_text(self) -> str:
        """Squelette de l'arbre (noms seuls) — entrée compacte de la consolidation."""
        lines: list[str] = []
        for a in self._arcs.values():
            lines.append(f"ARC: {a['name']}")
            for c in a["chapters"].values():
                lines.append(f"  CHAPITRE: {c['name']}")
                for s in c["scenes"].values():
                    lines.append(f"    SCENE: {s['name']}")
        return "\n".join(lines)

    def merge_chapters(self, into_name: str, merge_names: list[str]) -> bool:
        """Fusionne les chapitres `merge_names` dans `into_name` (tous arcs).

        Best-effort : les noms inconnus sont ignorés. Renvoie True si modifié.
        """
        target = self._find_chapter(into_name)
        if target is None:
            return False
        changed = False
        for mname in merge_names:
            key = str(mname).strip().lower()
            if not key or key == str(into_name).strip().lower():
                continue
            for a in self._arcs.values():
                src = a["chapters"].pop(key, None)
                if src is None or src is target:
                    continue
                self._fill_desc(target, src)
                for skey, sdict in src["scenes"].items():
                    if skey in target["scenes"]:
                        self._merge_scene_into(target["scenes"][skey], sdict)
                    else:
                        target["scenes"][skey] = sdict
                changed = True
        return changed

    def merge_scenes(self, chapter_name: str, into_name: str, merge_names: list[str]) -> bool:
        """Fusionne les scènes `merge_names` dans `into_name` au sein du chapitre."""
        chapter = self._find_chapter(chapter_name)
        if chapter is None:
            return False
        target = chapter["scenes"].get(str(into_name).strip().lower())
        if target is None:
            return False
        changed = False
        for mname in merge_names:
            key = str(mname).strip().lower()
            if not key or key == str(into_name).strip().lower():
                continue
            src = chapter["scenes"].pop(key, None)
            if src is None or src is target:
                continue
            self._merge_scene_into(target, src)
            changed = True
        return changed

    def _find_chapter(self, name: str) -> dict | None:
        key = str(name).strip().lower()
        for a in self._arcs.values():
            if key in a["chapters"]:
                return a["chapters"][key]
        return None

    def _merge_scene_into(self, target: dict, src: dict) -> None:
        self._fill_desc(target, src)
        self._append_field(target, src, "player_narration")
        self._append_field(target, src, "gm_notes")
        for rkey, rdict in src.get("rooms", {}).items():
            target["rooms"].setdefault(rkey, rdict)


class ImportCampaignUseCase:
    """Transforme un PDF de campagne en proposition d'arbre arc→chapitre→scène."""

    def __init__(
        self,
        llm: LLMProvider,
        extractor: PdfTextExtractor,
        chunk_target_tokens: int = _CHUNK_TARGET_TOKENS,
        map_concurrency: int = 1,
        structure_first: bool = False,
    ) -> None:
        self._llm = llm
        self._extractor = extractor
        self._chunk_target_tokens = chunk_target_tokens
        # `structure_first` : ranger d'abord le livre d'après SA structure (signets du PDF,
        # sinon titres repérés), sans IA. Le texte des scènes est alors celui du livre, mot
        # pour mot ; l'IA n'écrit que des aides (synopsis, fiches de PNJ) et la traduction.
        self._structure_first = structure_first
        # Taille (caractères) d'un lot de scènes confié à l'IA pour ses aides.
        self._aid_batch_chars = max(4_000, chunk_target_tokens * _CHARS_PER_TOKEN)
        self._translation_concurrency = DEFAULT_CONCURRENCY if map_concurrency > 1 else 1
        self._heartbeat_seconds = HEARTBEAT_INTERVAL_SECONDS
        self._aids_budget_seconds = AIDS_BUDGET_SECONDS
        self._translation_budget_seconds = TRANSLATION_BUDGET_SECONDS
        # Appels MAP par VAGUES de cette taille : l'ordre narratif est préservé
        # (fusion vague par vague, dans l'ordre du livre) mais le mur d'attente
        # des appels LLM est divisé d'autant. 1 = comportement séquentiel.
        self._map_concurrency = max(1, map_concurrency)

    async def execute(self, pdf_bytes: bytes, language: str = "fr") -> CampaignImportResult:
        """Variante non-streamée : traite tout puis renvoie l'arbre complet."""
        doc = self._extractor.extract(pdf_bytes)
        structured = self._structure(doc, language)
        if structured is not None:
            arcs, method = structured
            done: dict = {}
            async for event in self._structured_stream(doc, arcs, method, language):
                if event["type"] == "done":
                    done = event
            return CampaignImportResult(
                arcs=_arcs_from_dicts(done.get("arcs", [])),
                page_count=doc.page_count,
                ocr_page_count=doc.ocr_page_count,
                npcs=[NpcImportProposal(n["name"], n["description"]) for n in done.get("npcs", [])],
            )
        chunks = chunk_text(doc.full_text, self._chunk_target_tokens)
        toc_block = _format_toc(doc.toc)
        merger = _TreeMerger()
        total = len(chunks)
        for start in range(0, total, self._map_concurrency):
            wave = list(enumerate(chunks))[start:start + self._map_concurrency]
            results = await asyncio.gather(*(
                self._map_chunk(c, index=i, total=total, toc_block=toc_block, language=language)
                for i, c in wave
            ))
            for res in results:
                merger.add(res["arcs"])
                merger.add_npcs(res["npcs"])
        if total > 1:
            await self._consolidate(merger)
        return CampaignImportResult(
            arcs=merger.result(),
            page_count=doc.page_count,
            ocr_page_count=doc.ocr_page_count,
            npcs=merger.npcs(),
        )

    async def stream(self, pdf_bytes: bytes, language: str = "fr"):
        """Variante streamée : yield des évènements d'avancement.

        {"type":"extracting"}, puis {"type":"start", page_count, ocr_page_count,
        total}, puis un {"type":"progress", current, total, arc_count,
        chapter_count, scene_count} par morceau, et enfin
        {"type":"done", arcs:[...], page_count, ocr_page_count}.
        """
        yield {"type": "extracting"}

        doc = self._extractor.extract(pdf_bytes)
        structured = self._structure(doc, language)
        if structured is not None:
            arcs, method = structured
            async for event in self._structured_stream(doc, arcs, method, language):
                yield event
            return
        chunks = chunk_text(doc.full_text, self._chunk_target_tokens)
        toc_block = _format_toc(doc.toc)
        total = len(chunks)
        logger.info(
            "Import campagne (stream) : %s page(s) (%s via OCR), %s morceau(x), TOC %s.",
            doc.page_count, doc.ocr_page_count, total,
            "présente" if toc_block else "absente",
        )
        yield {
            "type": "start",
            "page_count": doc.page_count,
            "ocr_page_count": doc.ocr_page_count,
            "total": total,
        }

        merger = _TreeMerger()
        skipped = 0
        last_error: str | None = None
        done_count = 0
        # Canal de statut : les couches profondes (retry LLM, re-découpage) y
        # publient des messages destinés à l'UI — cf. import_status.notify_status.
        status_queue: asyncio.Queue = asyncio.Queue()
        status_token = set_status_queue(status_queue)
        try:
            # PARALLÉLISME : les morceaux sont traités par VAGUES de `map_concurrency`
            # appels simultanés. L'ordre narratif est préservé : la fusion se fait
            # vague par vague, dans l'ordre du livre.
            # RÉSILIENCE : un morceau qui échoue (provider saturé, quota, etc.) est
            # SAUTÉ — on ne perd pas tout l'import pour autant. On n'abandonne que
            # si AUCUN morceau ne passe (cf. après la boucle).
            # HEARTBEAT : keep-alive pendant la vague d'appels LLM pour ne jamais
            # laisser le flux SSE silencieux (sinon le Core coupe sur inactivité).
            for start in range(0, total, self._map_concurrency):
                wave = list(enumerate(chunks))[start:start + self._map_concurrency]
                gathered = asyncio.gather(
                    *(self._map_chunk(c, index=i, total=total, toc_block=toc_block, language=language)
                      for i, c in wave),
                    return_exceptions=True,
                )
                results: list | None = None
                async for kind, payload in with_heartbeat(gathered, status_queue=status_queue):
                    if kind == "heartbeat":
                        yield {"type": "heartbeat", "current": done_count + 1, "total": total}
                    elif kind == "status":
                        yield {"type": "status", "message": payload,
                               "current": done_count + 1, "total": total}
                    else:
                        results = payload
                for (i, _), res in zip(wave, results or []):
                    done_count += 1
                    if isinstance(res, LLMProviderError):
                        skipped += 1
                        last_error = str(res)
                        logger.warning("Morceau %s/%s ignoré (échec LLM) : %s", i + 1, total, res)
                        yield {"type": "chunk_failed", "current": i + 1, "total": total,
                               "message": str(res)[:300]}
                    elif isinstance(res, BaseException):
                        raise res  # bug inattendu : ne pas l'avaler en silence
                    else:
                        merger.add((res or {}).get("arcs") or [])
                        merger.add_npcs((res or {}).get("npcs") or [])
                    arcs, chapters, scenes = merger.counts()
                    yield {
                        "type": "progress",
                        "current": done_count,
                        "total": total,
                        "arc_count": arcs,
                        "chapter_count": chapters,
                        "scene_count": scenes,
                        "npc_count": len(merger.npcs()),
                        "skipped": skipped,
                    }

            if total > 0 and skipped == total:
                # Tout a échoué : "done" vide serait trompeur → erreur explicite.
                yield {"type": "error",
                       "message": "Tous les morceaux ont échoué auprès du fournisseur IA. "
                                  f"Dernier message : {last_error or 'inconnu'}"}
                return

            if total > 0 and merger.counts()[0] == 0 and not merger.npcs():
                # Le texte a été extrait mais le modèle n'a produit AUCUNE structure
                # exploitable : sans ce signal, l'UI reçoit un `done` vide et
                # l'utilisateur conclut à tort que le PDF est illisible.
                yield {"type": "error",
                       "message": "Le texte du PDF a été extrait, mais le modèle n'a produit "
                                  "aucune structure exploitable (réponses JSON vides ou coupées). "
                                  "Réduisez la taille des morceaux d'import, augmentez la fenêtre "
                                  "de contexte (num_ctx) ou essayez un autre modèle."}
                return

            # Consolidation finale : fusion des quasi-doublons inter-morceaux
            # (best-effort, voir _consolidate). Inutile sur un import mono-morceau.
            if total > 1:
                yield {"type": "consolidating", "total": total}
                async for kind, payload in with_heartbeat(
                    self._consolidate(merger), status_queue=status_queue
                ):
                    if kind == "heartbeat":
                        yield {"type": "heartbeat", "current": total, "total": total}
                    elif kind == "status":
                        yield {"type": "status", "message": payload,
                               "current": total, "total": total}

            yield {
                "type": "done",
                "arcs": _serialize_arcs(merger.result()),
                "npcs": [{"name": n.name, "description": n.description} for n in merger.npcs()],
                "page_count": doc.page_count,
                "ocr_page_count": doc.ocr_page_count,
                "skipped": skipped,
            }
        finally:
            reset_status_queue(status_token)

    # --- Import par la structure du livre ------------------------------------

    def _structure(self, doc, language: str) -> tuple[list[dict], str] | None:
        """Arbre de la campagne tiré de la structure du PDF, ou None s'il faut passer par
        l'IA (réglage coupé, PDF sans signets ni titres repérables, livre sans matière)."""
        if not self._structure_first:
            return None
        outline = book_outline(doc)
        if outline.method == NONE:
            logger.info("Import campagne : pas de structure exploitable dans ce PDF — découpage par l'IA.")
            return None
        arcs = campaign_from_outline(
            outline, default_arc=prompts.default_arc_name(language),
            overview_title=prompts.overview_title(language),
            appendix_arc=prompts.appendix_arc_name(language))
        if not arcs:
            return None
        return arcs, outline.method

    async def _structured_stream(self, doc, arcs: list[dict], method: str, language: str):
        """Campagne découpée par la structure du livre : le texte est déjà là. Deux passes de
        l'IA, toutes deux facultatives — un échec ne retire rien au texte : les AIDES (synopsis
        de chaque scène, fiches des PNJ nommés), puis la TRADUCTION si le livre n'est pas dans
        la langue de l'interface."""
        scenes = all_scenes(arcs)
        arc_count, chapter_count, scene_count, room_count = counts(arcs)
        # Les annexes (bestiaire, objets) ne reçoivent pas d'aides : leur synopsis est la liste
        # de ce qu'elles contiennent, et un profil de créature n'est pas un PNJ.
        batches = _aid_batches(played_scenes(arcs), self._aid_batch_chars)
        total = max(1, len(batches))
        logger.info("Import campagne : %s page(s), découpage par la structure du PDF (%s) : %s arc(s), "
                    "%s aventure(s), %s scène(s), %s salle(s), sans IA ; %s lot(s) d'aides.",
                    doc.page_count, method, arc_count, chapter_count, scene_count, room_count, len(batches))
        yield {"type": "start", "page_count": doc.page_count, "ocr_page_count": doc.ocr_page_count, "total": total}
        origin = "la table des matières du PDF" if method == BOOKMARKS else "les titres du livre"

        def progress(current: int, npc_count: int, skipped: int) -> dict:
            return {"type": "progress", "current": current, "total": total, "arc_count": arc_count,
                    "chapter_count": chapter_count, "scene_count": scene_count,
                    "npc_count": npc_count, "skipped": skipped}

        # L'avancement d'abord : à l'écran, il efface le message d'état en cours.
        yield progress(0, 0, 0)
        yield {"type": "status",
               "message": f"Découpage d'après {origin} : {chapter_count} aventure(s), "
                          f"{scene_count} scène(s), sans IA."}

        # L'arbre est livré AVANT les passes de l'IA : si le flux s'interrompt ensuite, le Core
        # a déjà la campagne, avec le texte du livre.
        yield {"type": "extracted", "arcs": arcs, "npcs": [], "page_count": doc.page_count,
               "ocr_page_count": doc.ocr_page_count, "split_method": method}

        # --- Aides : synopsis des scènes et fiches de PNJ --------------------------------
        npcs: dict[str, dict] = {}
        skipped = 0
        loop = asyncio.get_running_loop()
        deadline = loop.time() + self._aids_budget_seconds
        for index, batch in enumerate(batches):
            if loop.time() >= deadline:
                yield {"type": "status",
                       "message": "Temps imparti aux aides de l'IA dépassé : les scènes restantes "
                                  "gardent le début de leur texte en guise de synopsis."}
                break
            yield {"type": "status",
                   "message": f"Texte du livre repris tel quel ({scene_count} scène(s)). L'IA rédige les "
                              f"synopsis et relève les PNJ : lot {index + 1}/{total}…"}
            try:
                parsed: dict | None = None
                async for kind, payload in with_heartbeat(
                        self._aids(batch, language), interval=self._heartbeat_seconds):
                    if kind == "heartbeat":
                        yield {"type": "heartbeat", "current": index + 1, "total": total}
                    elif kind == "result":
                        parsed = payload
                _apply_aids(batch, parsed, npcs)
            except LLMProviderError as exc:
                skipped += 1
                logger.warning("Aides de l'IA : lot %s/%s ignoré : %s", index + 1, total, exc)
                yield {"type": "chunk_failed", "current": index + 1, "total": total, "message": str(exc)[:300]}
            yield progress(index + 1, len(npcs), skipped)

        # Créatures génériques prises pour des PNJ : jugées sur tout le texte du livre, tant
        # qu'il est dans sa langue d'origine.
        played = played_scenes(arcs)
        book_text = "\n".join(_aid_text(scene, 10 ** 9) for scene in played)
        npcs = {key: npc for key, npc in npcs.items() if not _is_generic(npc["name"], book_text)}
        # Personnes réelles (auteurs, éditeurs) : citées seulement là où le livre parle de lui-même.
        npcs = _met_in_the_adventure(npcs, played)

        # --- Traduction fidèle, si le livre n'est pas dans la langue de l'interface -------
        untranslated = 0
        sample = "\n".join(scene["gm_notes"] for scene in scenes)[:_DETECT_CHARS]
        source = detect_language(sample, default=language)
        if source != language and language in LANGUAGES:
            units, labels = _translation_units(scenes)
            try:
                async for kind, payload in translate_sections(
                        RulesTranslator(self._llm), units, source, language,
                        concurrency=self._translation_concurrency,
                        budget_seconds=self._translation_budget_seconds,
                        heartbeat_seconds=self._heartbeat_seconds,
                        with_titles=False, labels=labels):
                    if kind == "heartbeat":
                        yield {"type": "heartbeat", "current": total, "total": total}
                    elif kind == "status":
                        yield {"type": "status", "message": payload}
                    else:
                        untranslated = len(payload.untranslated)
                        _apply_translation(scenes, payload.sections)
                        if untranslated:
                            yield {"type": "status",
                                   "message": f"Traduction ({language_name(language)}) incomplète : "
                                              f"{untranslated} texte(s) sur {len(units)} gardent la langue du livre."}
            except LLMProviderError as exc:
                untranslated = len(units)
                logger.warning("Traduction de la campagne (%s) impossible : %s", language, exc)
                yield {"type": "status",
                       "message": f"Traduction ({language_name(language)}) impossible : {str(exc)[:200]}"}

        yield {
            "type": "done",
            "arcs": arcs,
            "npcs": list(npcs.values()),
            "page_count": doc.page_count,
            "ocr_page_count": doc.ocr_page_count,
            "skipped": skipped,
            "split_method": method,
            "source_language": source,
            "untranslated": untranslated,
        }

    async def _aids(self, batch: list[tuple[int, dict]], language: str) -> dict | None:
        """Un appel au modèle pour les aides d'un lot de scènes → JSON {scenes, npcs}."""
        listing = "\n\n".join(
            f"=== SCÈNE {number} : {scene['name']} ===\n{_aid_text(scene, self._aid_batch_chars // 2)}"
            for number, (_, scene) in enumerate(batch, start=1))
        prompt = prompts.AIDS_PROMPT.format(language_name=language_name(language), scenes=listing)
        raw = await generate_with_retry(self._llm, prompt, output_format=_AIDS_SCHEMA, temperature=_TEMPERATURE)
        parsed, _ = load_json_object(raw)
        return parsed if isinstance(parsed, dict) else None

    # --- Consolidation finale (fusion des quasi-doublons) ---------------------

    async def _consolidate(self, merger: _TreeMerger) -> None:
        """Une passe LLM sur le squelette pour fusionner les quasi-doublons.

        BEST-EFFORT : toute erreur (LLM indisponible, JSON invalide, noms
        inconnus) laisse l'arbre tel quel — la consolidation ne peut qu'améliorer,
        jamais bloquer un import.
        """
        _, chapters, scenes = merger.counts()
        if chapters + scenes < 3:
            return  # rien à dédoublonner sur un arbre minuscule
        skeleton = merger.skeleton_text()
        try:
            raw = await generate_with_retry(
                self._llm, prompts.CONSOLIDATE_PROMPT.format(skeleton=skeleton),
                output_format="json", temperature=0.0)
        except Exception as exc:  # noqa: BLE001 — best-effort STRICT : une erreur ici
            # (LLM, réseau, bug) ne doit JAMAIS faire perdre un import terminé.
            logger.warning("Consolidation ignorée (échec) : %s", exc)
            return
        parsed, _ = load_json_object(raw)
        if not isinstance(parsed, dict):
            logger.warning("Consolidation ignorée (réponse non-JSON).")
            return
        merged = 0
        for cm in parsed.get("chapter_merges") or []:
            if isinstance(cm, dict) and merger.merge_chapters(
                    str(cm.get("into") or ""), list(cm.get("merge") or [])):
                merged += 1
        for sm in parsed.get("scene_merges") or []:
            if isinstance(sm, dict) and merger.merge_scenes(
                    str(sm.get("chapter") or ""), str(sm.get("into") or ""),
                    list(sm.get("merge") or [])):
                merged += 1
        if merged:
            logger.info("Consolidation : %s fusion(s) de quasi-doublons appliquée(s).", merged)

    # --- MAP : un morceau → sous-arbre ---------------------------------------

    async def _map_chunk(
        self, chunk: str, *, index: int, total: int, toc_block: str = "", language: str = "fr"
    ) -> dict:
        """Phase MAP d'un morceau → {"arcs": [...], "npcs": [...]}."""
        return await self._extract_payload(
            chunk, index=index, total=total, depth=0, toc_block=toc_block, language=language)

    async def _extract_payload(
        self, text: str, *, index: int, total: int, depth: int, toc_block: str = "",
        language: str = "fr",
    ) -> dict:
        """Extrait l'arborescence + les PNJ d'un texte. Si la SORTIE est tronquée,
        retraite le texte en DEUX moitiés et concatène — le `_TreeMerger` final
        dédoublonne par nom (un arc/chapitre coupé entre les moitiés est recollé)."""
        toc_section = prompts.TOC_BLOCK.format(toc=toc_block) if toc_block else ""
        prompt = (
            prompts.MAP_SYSTEM.format(default_arc=prompts.default_arc_name(language))
            + prompts.language_block(language)
            + toc_section
            + f"\n\n--- EXTRAIT {index + 1}/{total} ---\n{text}\n\n"
            "Renvoie maintenant le JSON de l'arborescence."
        )
        try:
            raw = await generate_with_retry(
                self._llm, prompt, output_format=_TREE_SCHEMA, temperature=_TEMPERATURE)
        except LLMGenerationTimeout:
            # Génération trop lente pour la taille demandée (fréquent en local /
            # tier gratuit) : même remède que la troncature, deux moitiés →
            # sortie 2× plus courte. Re-lever si plus découpable.
            if depth >= _MAX_SPLIT_DEPTH:
                raise
            left, right = split_in_half(text)
            if not left or not right:
                raise
            logger.info(
                "Morceau %s : timeout de génération → re-découpage en 2 moitiés (niveau %s).",
                index, depth + 1)
            notify_status(
                f"Le modèle est trop lent sur le morceau {index + 1} : "
                "re-découpage en 2 moitiés plus digestes…")
            a = await self._extract_payload(
                left, index=index, total=total, depth=depth + 1, toc_block=toc_block, language=language)
            b = await self._extract_payload(
                right, index=index, total=total, depth=depth + 1, toc_block=toc_block, language=language)
            return {"arcs": a["arcs"] + b["arcs"], "npcs": a["npcs"] + b["npcs"]}
        payload, truncated = self._parse_payload(raw, index=index)

        if truncated and depth < _MAX_SPLIT_DEPTH:
            left, right = split_in_half(text)
            if left and right:
                logger.info(
                    "Morceau %s : sortie tronquée → re-découpage en 2 moitiés (niveau %s).",
                    index, depth + 1)
                notify_status(
                    f"Réponse du modèle coupée sur le morceau {index + 1} : "
                    "re-découpage en 2 moitiés plus digestes…")
                a = await self._extract_payload(
                    left, index=index, total=total, depth=depth + 1, toc_block=toc_block, language=language)
                b = await self._extract_payload(
                    right, index=index, total=total, depth=depth + 1, toc_block=toc_block, language=language)
                return {"arcs": a["arcs"] + b["arcs"], "npcs": a["npcs"] + b["npcs"]}
        if truncated:
            logger.warning(
                "Morceau %s : sortie tronquée, profondeur max atteinte — partiel conservé.", index)
        return payload

    @staticmethod
    def _parse_payload(raw: str, *, index: int) -> tuple[dict, bool]:
        """Parse robuste → ({"arcs", "npcs"}, tronqué). `tronqué`=True si partiel."""
        empty = {"arcs": [], "npcs": []}
        parsed, recovered = load_json_object(raw)
        if parsed is None:
            truncated = looks_like_truncated_json(raw)
            if not truncated:
                logger.warning(
                    "Morceau %s : aucun objet JSON exploitable, ignoré. "
                    "Début de la réponse du modèle : %r",
                    index, (raw or "").strip()[:300] or "(réponse VIDE)")
            return empty, truncated
        if isinstance(parsed, dict):
            arcs = parsed.get("arcs", [])
            npcs = parsed.get("npcs", [])
            return {
                "arcs": arcs if isinstance(arcs, list) else [],
                "npcs": npcs if isinstance(npcs, list) else [],
            }, recovered
        return empty, recovered


# --- Import par la structure du livre : lots d'aides, traduction ------------------------------

def _aid_text(scene: dict, limit: int) -> str:
    """Texte d'une scène confié au modèle pour ses aides : ses notes et ses salles, borné.

    Un lieu explorable s'ouvre sur la liste de ses pièces : son texte est surtout dans leurs
    descriptions, dont le modèle ne verra que le début."""
    names = "; ".join(room["name"] for room in scene["rooms"])[:_ROOM_LIST_CHARS]
    listing = f"[Lieu explorable, {len(scene['rooms'])} pièce(s) : {names}]" if names else ""
    rooms = "\n\n".join(f"{room['name']}\n{room['description']}" for room in scene["rooms"])
    return "\n\n".join(part for part in (listing, scene["gm_notes"], rooms) if part)[:limit]


def _aid_batches(scenes: list[dict], budget_chars: int) -> list[list[tuple[int, dict]]]:
    """Scènes regroupées en lots, dans l'ordre du livre, chacun sous `budget_chars`. Une
    scène plus longue que la moitié du budget y est bornée (cf. _aid_text) : seules les aides
    en dépendent, son texte reste entier."""
    batches: list[list[tuple[int, dict]]] = []
    current: list[tuple[int, dict]] = []
    size = 0
    for index, scene in enumerate(scenes):
        length = min(len(_aid_text(scene, budget_chars // 2)), budget_chars // 2) + len(scene["name"]) + 30
        if current and (size + length > budget_chars or len(current) >= _MAX_SCENES_PER_BATCH):
            batches.append(current)
            current, size = [], 0
        current.append((index, scene))
        size += length
    if current:
        batches.append(current)
    return batches


def _fold(text: str) -> str:
    return " ".join("".join(c.lower() if c.isalnum() else " " for c in text).split())


def _apply_aids(batch: list[tuple[int, dict]], parsed: dict | None, npcs: dict[str, dict]) -> None:
    """Range les aides du modèle : le synopsis de chaque scène, et les PNJ dont le NOM figure
    bien dans le texte du lot (un PNJ inventé est écarté)."""
    if not parsed:
        return
    for item in parsed.get("scenes") or []:
        if not isinstance(item, dict):
            continue
        try:
            number = int(item.get("n"))
        except (TypeError, ValueError):
            continue
        synopsis = " ".join(str(item.get("synopsis") or "").split())
        if 1 <= number <= len(batch) and synopsis:
            batch[number - 1][1]["description"] = synopsis[:_MAX_SYNOPSIS_CHARS]
    haystack = _fold("\n".join(scene["name"] + "\n" + _aid_text(scene, 10 ** 9) for _, scene in batch))
    for item in parsed.get("npcs") or []:
        if not isinstance(item, dict):
            continue
        # Appel de note collé au nom par la mise en page (« King RatII », « RidwikI »).
        name = _FOOTNOTE_MARK.sub("", " ".join(str(item.get("name") or "").split()))
        key = _fold(name)
        # Un nom sans majuscule (« ogre », « gobelins ») est une créature générique ; un nom
        # tout en capitales (« ZOMBIE SARGASSIEN ») est le titre d'un profil de créature.
        if len(key) < 3 or key not in haystack or not any(c.isupper() for c in name) or name.isupper():
            continue
        description = " ".join(str(item.get("description") or "").split())
        if _is_group(name, description):
            continue
        known = _same_npc(name, npcs)
        if known is None:
            npcs[key] = {"name": name, "description": description}
            continue
        # Déjà relevé, parfois sous un nom plus court (« Arumvel », « Arumvel the Wicked ») :
        # on garde le nom le plus complet et la fiche la plus fournie.
        if len(name) > len(known["name"]):
            known["name"] = name
        if len(description) > len(known["description"]):
            known["description"] = description


# Titres placés devant un nom : « dame Cynaëlle » et « Cynaëlle de Tyrmallan » sont la même.
_HONORIFICS = frozenset("""
    dame sire seigneur maitre maitresse capitaine lieutenant commandant commandante sergent general
    pere mere frere soeur sœur roi reine prince princesse baron baronne comte comtesse duc duchesse
    docteur professeur messire monsieur madame mademoiselle
    lord lady sir captain master mistress father mother brother sister king queen duke duchess
    count countess doctor dr professor mr mrs miss
""".split())


_ARTICLES = frozenset({"le", "la", "l", "les", "the"})


def _bare_name(key: str) -> str:
    """Nom sans l'article ni les titres qui le précèdent (au moins un mot est gardé)."""
    words = key.split()
    while len(words) > 1 and (words[0] in _ARTICLES or _strip_accents(words[0]) in _HONORIFICS):
        words.pop(0)
    return " ".join(words)


def _strip_accents(text: str) -> str:
    return "".join(c for c in unicodedata.normalize("NFD", text) if unicodedata.category(c) != "Mn")


def _aliases(name: str) -> list[str]:
    """Noms sous lesquels un PNJ est connu : « Arvell/Alezzandro » en porte deux."""
    return [alias for alias in (_bare_name(_fold(part)) for part in name.split("/")) if alias]


def _same_npc(name: str, npcs: dict[str, dict]) -> dict | None:
    """PNJ déjà relevé sous ce nom — à un titre près, à un tiret près (« Trois-Doigts »,
    « Troisdoigts ») — ou sous un nom dont celui-ci est le début (ou l'inverse)."""
    names = _aliases(name)
    for entry in npcs.values():
        for other in _aliases(entry["name"]):
            for mine in names:
                if (mine.replace(" ", "") == other.replace(" ", "")
                        or mine.startswith(other + " ") or other.startswith(mine + " ")):
                    return entry
    return None


_FOOTNOTE_MARK = re.compile(r"(?<=[a-zà-ÿ])I{1,3}$")
_FOOTNOTE_IN_TEXT = re.compile(r"(?<=[a-zà-ÿ])I{1,3}(?![^\W\d_])")
# Mots qui désignent un groupe, en tête ou en fin de nom (« Rump family », « Légion noire »).
_GROUP_NAME_WORDS = frozenset("""
    famille family clan guilde guild legion ordre order tribu tribe culte cult secte sect faction
    gardes guards soldats soldiers villageois villagers cultistes cultists pirates bandits milice militia
""".split())
# Début d'une fiche qui décrit un groupe : « Ce sont… », « C'est un clan… », « La famille… ».
_GROUP_DESCRIPTION = re.compile(
    r"^(?:ce sont|ils sont|elles sont|they are|these are|those are)\b"
    r"|^(?:(?:c est|il s agit d|it is|this is)\s+)?(?:(?:un|une|le|la|l|ce|cet|cette|ces|d un|d une|a|an|the|this)\s+)?"
    r"(?:clan|guilde|guild|secte|sect|culte|cult|groupe|group|faction|organisation|organization|famille|family"
    r"|peuple|race|tribu|tribe|ordre|order|espece|species|bande|band|gang|compagnie|company)\b")


_COUNT_WORDS = frozenset("""
    two three four five six seven eight nine ten eleven twelve several many some
    deux trois quatre cinq six sept huit neuf dix onze douze plusieurs quelques
""".split())


_LETTER = r"[^\W\d_]"
_ELISION = re.compile(r"^l['’]", re.IGNORECASE)
_INDEFINITE = "|".join(sorted({"un", "une", "des", "a", "an", *_COUNT_WORDS}, key=len, reverse=True))


def _without_article(name: str) -> list[str]:
    """Mots du nom sans l'article qui le précède : « La commandante », « L'aubergiste »."""
    words = name.split()
    if len(words) > 1 and words[0].lower() in _ARTICLES:
        words = words[1:]
    elif words and _ELISION.match(words[0]) and len(words[0]) > 2:
        words = [_ELISION.sub("", words[0]), *words[1:]]
    return words


def _is_unique_role(phrase: str, book_text: str) -> bool:
    """Le livre parle-t-il de CE personnage plutôt que d'une créature parmi d'autres ?

    Un rôle unique sans nom est toujours désigné par l'article défini (« la commandante »,
    « the innkeeper ») ; une créature générique apparaît aussi avec un article indéfini, un
    nombre ou au pluriel (« a wraith », « deux gobelins », « ghosts »)."""
    target = re.escape(phrase)
    flags = re.IGNORECASE
    definite = re.findall(rf"(?<!{_LETTER})(?:le |la |l['’]|the ){target}(?!{_LETTER})", book_text, flags)
    indefinite = re.search(rf"(?<!{_LETTER})(?:{_INDEFINITE}|\d+) {target}", book_text, flags)
    plural = re.search(rf"(?<!{_LETTER}){target}(?:s|es|x)(?!{_LETTER})", book_text, flags)
    return len(definite) >= 2 and not indefinite and not plural


def _is_generic(name: str, book_text: str) -> bool:
    """Le nom est-il celui d'une créature générique plutôt que d'un personnage ?

    « Nine ghouls » commence par un nombre. Sinon, pour un nom dont seul le premier mot porte
    une majuscule (« Wraith », « Giant rat »), on regarde comment le livre l'écrit : un nom
    commun y figure en minuscules (« a wraith ») et jamais avec une majuscule en cours de
    phrase ; un nom propre, si (« led by Key », « Paltuis le mage »). Un nom commun reste un
    PNJ quand il désigne un rôle unique (« la commandante » : cf. _is_unique_role)."""
    words = _without_article(name)
    if not words:
        return True
    first = words[0]
    if first[0].isdigit() or first.lower() in _COUNT_WORDS:
        return True
    if any(word[:1].isupper() for word in words[1:]):
        return False
    capital = first[:1].upper() + first[1:]
    common = re.search(rf"(?<!{_LETTER}){re.escape(first.lower())}(?!{_LETTER})", book_text)
    proper = re.search(rf"[a-zà-ÿ,;:] {re.escape(capital)}(?!{_LETTER})", book_text)
    if not common or proper:
        return False
    return not _is_unique_role(" ".join(words).lower(), book_text)


# Titres des textes où le livre parle de lui-même : préface, note de l'auteur, mode d'emploi.
_FRONT_MATTER = re.compile(
    r"^(?:foreword|preface|avant propos|a note from|note from|notes? de l auteur|notes? des auteurs"
    r"|mot de l auteur|about the authors?|a propos de l auteur|a propos des auteurs|acknowledg\w*"
    r"|remerciements|dedication|dedicace|how this book|how to use|using this"
    r"|about this (?:book|adventure|module)|comment utiliser|a propos de (?:ce|cet|cette))\b")
# Une année de notre monde et un mot d'édition dans le même texte : l'histoire du livre, pas celle
# de l'aventure (« First published in 1977… », « Financé sur Kickstarter en 2019 »).
_REAL_YEAR = re.compile(r"(?<!\d)(?:19[7-9]\d|20[0-3]\d)(?!\d)")
_PUBLISHING = re.compile(
    r"\b(?:publish\w*|publi[ée]e?s?|kickstarter|copyright|play-?test\w*|isbn|reprint\w*|r[ée][ée]dit\w*"
    r"|game designers?|role-?playing|jeux? de r[ôo]le)\b|©", re.IGNORECASE)


def _is_about_the_book(scene: dict) -> bool:
    """La scène parle-t-elle du livre (préface, historique de l'édition) plutôt que de l'aventure ?"""
    titles = [_strip_accents(_fold(part)) for part in scene["name"].split("›")]
    if any(_FRONT_MATTER.match(title) for title in titles):
        return True
    text = scene["gm_notes"]
    return bool(_REAL_YEAR.search(text) and _PUBLISHING.search(text))


def _met_in_the_adventure(npcs: dict[str, dict], scenes: list[dict]) -> dict[str, dict]:
    """PNJ dont le nom figure dans l'aventure elle-même. Une personne citée seulement dans une
    préface ou dans l'historique de l'édition (un auteur, un éditeur) est une personne réelle."""
    fiction = [scene for scene in scenes if not _is_about_the_book(scene)]
    if not fiction or len(fiction) == len(scenes):
        return npcs
    raw = "\n".join(scene["name"] + "\n" + _aid_text(scene, 10 ** 9) for scene in fiction)
    # Un appel de note collé au nom (« PandemagisticatorII ») ne doit pas le rendre introuvable.
    text = " " + _fold(_FOOTNOTE_IN_TEXT.sub("", raw)) + " "
    return {key: npc for key, npc in npcs.items()
            if any(f" {alias} " in text for alias in _aliases(npc["name"]))}


def _is_group(name: str, description: str) -> bool:
    """Le nom ou la fiche désigne-t-il un groupe (peuple, clan, gardes) plutôt qu'un individu ?"""
    words = _strip_accents(_fold(name)).split()
    if not words or words[0] in ("les", "des") or words[0] in _GROUP_NAME_WORDS or words[-1] in _GROUP_NAME_WORDS:
        return True
    return bool(_GROUP_DESCRIPTION.match(_strip_accents(_fold(description))))


def _translation_units(scenes: list[dict]) -> tuple[dict[str, str], dict[str, str]]:
    """Textes à traduire (notes des scènes, descriptions des salles), repérés par une clé, et
    leur libellé pour les messages d'avancement."""
    units: dict[str, str] = {}
    labels: dict[str, str] = {}
    for index, scene in enumerate(scenes):
        if scene["gm_notes"].strip():
            units[f"s{index}"] = scene["gm_notes"]
            labels[f"s{index}"] = scene["name"]
        for rank, room in enumerate(scene["rooms"]):
            if room["description"].strip():
                units[f"s{index}r{rank}"] = room["description"]
                labels[f"s{index}r{rank}"] = f"{scene['name']} › {room['name']}"
    return units, labels


def _apply_translation(scenes: list[dict], translated: dict[str, str]) -> None:
    """Remet chaque texte traduit à sa place. Un texte non traduit revient tel quel."""
    for index, scene in enumerate(scenes):
        scene["gm_notes"] = translated.get(f"s{index}", scene["gm_notes"])
        for rank, room in enumerate(scene["rooms"]):
            room["description"] = translated.get(f"s{index}r{rank}", room["description"])


def _arcs_from_dicts(arcs: list[dict]) -> list[ArcProposal]:
    return [
        ArcProposal(arc["name"], arc["description"], arc.get("type", "LINEAR"), [
            ChapterProposal(chapter["name"], chapter["description"], [
                SceneProposal(scene["name"], scene["description"], scene["player_narration"], scene["gm_notes"],
                              [RoomProposal(r["name"], r["description"], r["enemies"], r["loot"])
                               for r in scene["rooms"]])
                for scene in chapter["scenes"]])
            for chapter in arc["chapters"]])
        for arc in arcs
    ]


def _serialize_arcs(arcs: list[ArcProposal]) -> list[dict]:
    """Sérialise l'arbre de dataclasses en dicts JSON pour le flux SSE."""
    return [
        {
            "name": a.name,
            "description": a.description,
            "type": a.arc_type,
            "chapters": [
                {
                    "name": c.name,
                    "description": c.description,
                    "scenes": [
                        {
                            "name": s.name,
                            "description": s.description,
                            "player_narration": s.player_narration,
                            "gm_notes": s.gm_notes,
                            "rooms": [
                                {
                                    "name": r.name,
                                    "description": r.description,
                                    "enemies": r.enemies,
                                    "loot": r.loot,
                                }
                                for r in s.rooms
                            ],
                        }
                        for s in c.scenes
                    ],
                }
                for c in a.chapters
            ],
        }
        for a in arcs
    ]
