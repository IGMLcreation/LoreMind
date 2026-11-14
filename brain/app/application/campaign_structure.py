"""Arbre d'un livre de campagne → arcs, aventures (chapitres), scènes et salles — sans IA.

Le livre dit lui-même comment il est découpé (cf. pdf_structure.book_outline). Ici on range
cet arbre dans les entités de l'appli, sans réécrire un mot : le texte d'une scène est la
tranche du livre qui lui correspond.

  - Les chapitres du livre deviennent les AVENTURES (chapitres de l'appli). Si le livre est
    découpé en parties (« Part 1 », « Acte II », « Livre premier »), elles deviennent les ARCS ;
    sinon tout va dans un seul arc.
  - Les sections d'un chapitre deviennent ses SCÈNES. Une section trop longue est rendue par
    ses sous-sections ; le texte d'introduction d'un chapitre fait une scène de présentation.
  - Une section dont les sous-sections sont des lieux numérotés (« 1. Entrée », « A3. Poste
    de garde », « Area 4 ») est un lieu explorable : UNE scène, ses lieux en SALLES.
  - Couverture, crédits, sommaire, index et mentions légales ne sont pas repris.
  - Les ANNEXES (bestiaire, objets magiques, aides de jeu) ne sont pas des scènes à jouer :
    elles vont dans un arc à part, en ordre libre, regroupées en quelques scènes de lecture
    plutôt qu'en une scène par créature ou par objet.

Ce module ne remplit ni le synopsis d'une scène ni les fiches de PNJ : ce sont des aides
écrites par l'IA, ajoutées ensuite (cf. import_campaign). Sans IA, le synopsis est le début du
texte de la scène.

Logique pure : elle ne voit qu'un `BookOutline`.
"""
from __future__ import annotations

import re
import unicodedata

from app.application.pdf_structure import BookOutline, OutlineNode, outline_text

# Au-delà, une section qui a des sous-sections est rendue par elles : une scène se lit d'une
# traite pendant la partie.
MAX_SCENE_CHARS = 15_000
# En-deçà, un texte d'introduction ne fait pas une scène à lui seul : il ouvre la suivante.
MIN_TEXT_CHARS = 200
SEPARATOR = " › "
# Longueur du synopsis de repli (le début du texte de la scène).
LEAD_CHARS = 240

# Titres de premier niveau qui ne sont pas de la matière de jeu.
_SKIPPED_TITLES = {
    "cover", "couverture", "front cover", "back cover", "quatrieme de couverture", "title page",
    "page de titre", "credits", "credit", "contents", "table of contents", "table des matieres",
    "sommaire", "index", "legal", "legal appendix", "license", "licence", "open game license",
    "open game licence", "ogl", "copyright", "colophon", "mentions legales",
}
_SKIPPED_STARTS = ("table of contents", "table des matieres", "open game licen", "credits", "legal ")
_FILE_NAME = re.compile(r"\.(pdf|indd|docx?|qxp)$", re.IGNORECASE)
_COVER = re.compile(r"\b(cover|couverture)\b")
_COVER_MAX_CHARS = 2_000
# Un nœud est une enveloppe s'il porte au moins cette part du livre et assez de sous-sections.
_WRAPPER_SHARE = 0.6
_WRAPPER_CHILDREN = 3

# Annexes : « Appendix A », « Annexe 2 », et en fin de livre les titres de matière de référence.
_APPENDIX = re.compile(r"^(?:appendix|appendices|appendice|annexe|annexes)\b")
_REFERENCE_TITLES = (
    "new monsters", "new creatures", "new magic items", "new spells", "new items", "magic items",
    "monsters", "creatures", "bestiary", "handouts", "pregenerated characters", "glossary",
    "nouveaux monstres", "nouvelles creatures", "nouveaux objets", "nouveaux sorts", "objets magiques",
    "monstres", "bestiaire", "aides de jeu", "personnages pretires", "pretires", "glossaire",
)
_TITLE_CHARS = 40

# « Part 1 », « Partie II », « Act Three », « Livre premier », « Tome 2 ».
_PART = re.compile(
    r"^(?:part|partie|act|acte|book|livre|tome|volume)\b[\s.:–—-]*"
    r"(?:\d+|[ivxlc]+|one|two|three|four|five|six|un|une|deux|trois|quatre|cinq|six|"
    r"premi[eè]re?|seconde?|deuxi[eè]me|troisi[eè]me|quatri[eè]me)\b",
    re.IGNORECASE,
)
# Lieu numéroté d'un donjon : « 1. Entrée », « A3. Poste de garde », « T-10. Antre »,
# « 12 – Crypte », « Area 4: Hall », « Salle 2 ».
_AREA = re.compile(
    r"^(?:(?:area|zone|salle|room|pi[eè]ce|location|lieu)\s+)?(?:[A-Za-z]{1,2}-?)?\d{1,3}[a-z]?\s*[.:)–—-]\s*\S"
    r"|^(?:area|zone|salle|room|pi[eè]ce)\s+[A-Za-z]?\d",
    re.IGNORECASE,
)


def _fold(text: str) -> str:
    text = unicodedata.normalize("NFD", text)
    text = "".join(c for c in text if unicodedata.category(c) != "Mn").lower()
    return re.sub(r"[^a-z0-9]+", " ", text).strip()


def is_skipped(title: str) -> bool:
    """Le titre désigne-t-il une partie du livre qui n'est pas de la matière de jeu ?"""
    folded = _fold(title)
    return (not folded or folded in _SKIPPED_TITLES or folded.startswith(_SKIPPED_STARTS)
            or bool(_FILE_NAME.search(title.strip())))


def lead(text: str, limit: int = LEAD_CHARS) -> str:
    """Début du texte : son premier paragraphe ordinaire, coupé à la fin d'une phrase."""
    for paragraph in text.split("\n\n"):
        paragraph = " ".join(paragraph.split())
        if not paragraph or paragraph.startswith(("#", "|", "- ")):
            continue
        if len(paragraph) <= limit:
            return paragraph
        cut = max(paragraph.rfind(mark, 0, limit) for mark in (". ", "! ", "? ", "… "))
        if cut >= limit // 3:
            return paragraph[:cut + 1]
        cut = paragraph.rfind(" ", 0, limit)
        return paragraph[:cut if cut > 0 else limit] + "…"
    return ""


def _content_nodes(outline: BookOutline) -> list[OutlineNode]:
    """Nœuds de premier niveau qui portent la matière du livre.

    Les signets d'un PDF sont souvent mal rangés : tout le livre sous un signet au nom de
    fichier (« Hall of the Rainbow Mage 5e.pdf »), ou sous « Crédits ». Un nœud qui contient
    l'essentiel du livre est donc une ENVELOPPE : ce sont ses enfants, les chapitres — même si
    son titre est de ceux qu'on ne reprend pas. Sont ensuite écartés la couverture, les
    crédits, le sommaire, l'index, les mentions légales, et les nœuds presque vides
    (légendes de cartes)."""
    nodes = list(outline.nodes)
    total = sum(node.chars for node in nodes)
    while True:
        # Un gros bestiaire en annexe n'est pas l'enveloppe du livre.
        wrapper = next((node for node in nodes
                        if len(node.children) >= _WRAPPER_CHILDREN and node.chars >= _WRAPPER_SHARE * total
                        and not _is_reference_title(node.title)), None)
        if wrapper is None:
            break
        position = nodes.index(wrapper)
        own: list[OutlineNode] = []
        if len(wrapper.text) >= MIN_TEXT_CHARS and not is_skipped(wrapper.title):
            own = [OutlineNode(wrapper.title, wrapper.level, wrapper.page, wrapper.text)]
        nodes[position:position + 1] = [*own, *wrapper.children]
    return [node for node in nodes if not _left_out(node)]


def _left_out(node: OutlineNode) -> bool:
    if is_skipped(node.title) or node.chars < MIN_TEXT_CHARS:
        return True
    # « … Cover PDF », « Back Cover » : une couverture, tant qu'elle ne porte presque rien.
    return bool(_COVER.search(_fold(node.title))) and node.chars < _COVER_MAX_CHARS


def _scene(name: str, notes: str, rooms: list[dict] | None = None) -> dict:
    return {"name": name, "description": "", "player_narration": "", "gm_notes": notes.strip(),
            "rooms": rooms or []}


def _join(*parts: str) -> str:
    return "\n\n".join(part for part in parts if part and part.strip())


def _areas(node: OutlineNode) -> list[OutlineNode]:
    """Sous-sections qui sont des lieux numérotés — si elles sont au moins deux et la majorité."""
    areas = [child for child in node.children if _AREA.match(child.title)]
    return areas if len(areas) >= 2 and len(areas) * 2 >= len(node.children) else []


def _explorable(node: OutlineNode, name: str, intro: str, path: list[str], out: list[dict]) -> None:
    """Un lieu explorable : une scène, ses lieux numérotés en salles.

    Ses autres sous-sections restent dans le texte de la scène — sauf celles qui sont
    elles-mêmes un lieu explorable, ou trop longues : elles font leurs propres scènes, à la
    suite (un donjon rangé sous la région qui y mène garde ainsi ses salles)."""
    areas = _areas(node)
    inside: list[OutlineNode] = []
    apart: list[OutlineNode] = []
    for child in node.children:
        if child in areas:
            continue
        on_its_own = bool(_areas(child)) or (bool(child.children) and child.chars > MAX_SCENE_CHARS)
        (apart if on_its_own else inside).append(child)
    notes = _join(intro, node.text, *(_join(f"### {child.title}", outline_text(child, 1)) for child in inside))
    rooms = [{"name": area.title, "description": outline_text(area), "enemies": "", "loot": ""} for area in areas]
    out.append(_scene(name, notes, rooms))
    for child in apart:
        _scenes(child, path, out)


def _scenes(node: OutlineNode, path: list[str], out: list[dict], intro: str = "") -> None:
    """Scènes que donne `node`, section d'un chapitre. `path` : ses ancêtres sous le chapitre."""
    name = SEPARATOR.join([*path, node.title][-2:])
    if _areas(node):
        _explorable(node, name, intro, [*path, node.title], out)
        return
    if node.children and node.chars > MAX_SCENE_CHARS:
        own = _join(intro, node.text)
        carry = ""
        if len(own) >= MIN_TEXT_CHARS:
            out.append(_scene(name, own))
        else:
            carry = own
        for position, child in enumerate(node.children):
            _scenes(child, [*path, node.title], out, carry if position == 0 else "")
        return
    out.append(_scene(name, _join(intro, outline_text(node))))


def _reference_nodes(nodes: list[OutlineNode]) -> list[OutlineNode]:
    """Nœuds de premier niveau qui sont des annexes : ceux qui s'appellent ainsi, et en fin de
    livre ceux dont le titre annonce de la matière de référence (« New Creatures »,
    « Bestiaire »). Aucun si tout le livre en serait : ce n'est alors pas une campagne."""
    found = [node for node in nodes if _APPENDIX.match(_fold(node.title))]
    for node in reversed(nodes):
        folded = _fold(node.title)
        if node in found:
            continue
        if folded in _REFERENCE_TITLES or folded.startswith(_REFERENCE_TITLES):
            found.append(node)
        else:
            break
    return [] if len(found) == len(nodes) else [node for node in nodes if node in found]


def _is_reference_title(title: str) -> bool:
    folded = _fold(title)
    return bool(_APPENDIX.match(folded)) or folded in _REFERENCE_TITLES or folded.startswith(_REFERENCE_TITLES)


def _entries(node: OutlineNode) -> list[OutlineNode]:
    """Sous-sections d'une annexe, une trop longue étant rendue par les siennes."""
    out: list[OutlineNode] = []
    for child in node.children:
        if child.children and child.chars > MAX_SCENE_CHARS:
            if child.text.strip():
                out.append(OutlineNode(child.title, child.level, child.page, child.text))
            out.extend(_entries(child))
        else:
            out.append(child)
    return out


def _reference_scene(group: list[OutlineNode], intro: str) -> dict:
    """Une scène de lecture pour des entrées d'annexe qui se suivent."""
    if len(group) == 1:
        entry = group[0]
        scene = _scene(entry.title, _join(intro, outline_text(entry)))
        titles = [child.title for child in entry.children]
    else:
        first, last = group[0].title[:_TITLE_CHARS], group[-1].title[:_TITLE_CHARS]
        scene = _scene(f"{first} – {last}", _join(intro, *(
            _join(f"### {entry.title}", outline_text(entry, 1)) for entry in group)))
        titles = [entry.title for entry in group]
    # Synopsis : ce que la scène contient. L'IA n'en rédige pas pour une annexe.
    scene["description"] = ", ".join(titles)[:LEAD_CHARS]
    return scene


def _reference_chapter(node: OutlineNode, overview_title: str) -> dict:
    """Une annexe : ses entrées regroupées, dans l'ordre du livre, en scènes de lecture."""
    entries = _entries(node)
    scenes: list[dict] = []
    if not entries:
        scenes.append(_scene(node.title, node.text))
    else:
        intro = ""
        if len(node.text) >= MIN_TEXT_CHARS:
            scenes.append(_scene(overview_title, node.text))
        else:
            intro = node.text
        group: list[OutlineNode] = []
        size = 0
        for entry in entries:
            if group and size + entry.chars > MAX_SCENE_CHARS:
                scenes.append(_reference_scene(group, intro))
                group, size, intro = [], 0, ""
            group.append(entry)
            size += entry.chars
        scenes.append(_reference_scene(group, intro))
    return {"name": node.title, "description": "", "scenes": _unique(scenes)}


def _unique(scenes: list[dict]) -> list[dict]:
    """Scènes non vides, noms uniques dans le chapitre."""
    seen: dict[str, int] = {}
    out: list[dict] = []
    for scene in scenes:
        if not scene["gm_notes"] and not scene["rooms"]:
            continue
        count = seen.get(scene["name"], 0) + 1
        seen[scene["name"]] = count
        if count > 1:
            scene["name"] = f"{scene['name']} ({count})"
        scene["description"] = scene["description"] or lead(scene["gm_notes"])
        out.append(scene)
    return out


def _chapter(node: OutlineNode, overview_title: str) -> dict:
    scenes: list[dict] = []
    if _areas(node):
        _explorable(node, node.title, "", [], scenes)
    elif not node.children:
        scenes.append(_scene(node.title, node.text))
    else:
        carry = ""
        if len(node.text) >= MIN_TEXT_CHARS:
            scenes.append(_scene(overview_title, node.text))
        else:
            carry = node.text
        for position, child in enumerate(node.children):
            _scenes(child, [], scenes, carry if position == 0 else "")
    return {"name": node.title, "description": "", "scenes": _unique(scenes)}


def campaign_from_outline(
    outline: BookOutline,
    *,
    default_arc: str = "Aventure principale",
    overview_title: str = "Présentation",
    appendix_arc: str = "Annexes",
) -> list[dict]:
    """Arcs → chapitres → scènes → salles, au format du flux d'import (dicts).

    Chaque scène porte son texte dans `gm_notes` (le livre, mot pour mot) et, en synopsis de
    repli, le début de ce texte dans `description`. Les annexes forment un dernier arc, marqué
    `reference` : de la lecture, pas des scènes à jouer. Liste vide si le livre n'a pas de matière."""
    nodes = _content_nodes(outline)
    reference = _reference_nodes(nodes)
    nodes = [node for node in nodes if node not in reference]
    parts = [node for node in nodes if _PART.match(node.title.strip())]
    arcs: list[dict] = []
    if len(parts) >= 2:
        # Livre découpé en parties : chacune est un arc, ses chapitres sont les aventures.
        for node in nodes:
            if node in parts and node.children:
                chapters = [_chapter(child, overview_title) for child in node.children]
                if len(node.text) >= MIN_TEXT_CHARS:
                    chapters.insert(0, {"name": overview_title, "description": "",
                                        "scenes": _unique([_scene(overview_title, node.text)])})
            else:
                chapters = [_chapter(node, overview_title)]
            arcs.append({"name": node.title, "description": "", "type": "LINEAR", "chapters": chapters})
    else:
        arcs.append({"name": default_arc, "description": "", "type": "LINEAR",
                     "chapters": [_chapter(node, overview_title) for node in nodes]})
    if reference:
        # Ordre libre : on consulte une annexe, on ne la joue pas à la suite.
        arcs.append({"name": appendix_arc, "description": "", "type": "HUB", "reference": True,
                     "chapters": [_reference_chapter(node, overview_title) for node in reference]})

    for arc in arcs:
        arc["chapters"] = [chapter for chapter in arc["chapters"] if chapter["scenes"]]
    return [arc for arc in arcs if arc["chapters"]]


def counts(arcs: list[dict]) -> tuple[int, int, int, int]:
    """(arcs, chapitres, scènes, salles)."""
    chapters = [chapter for arc in arcs for chapter in arc["chapters"]]
    scenes = [scene for chapter in chapters for scene in chapter["scenes"]]
    return len(arcs), len(chapters), len(scenes), sum(len(scene["rooms"]) for scene in scenes)


def all_scenes(arcs: list[dict]) -> list[dict]:
    """Toutes les scènes, dans l'ordre du livre."""
    return [scene for arc in arcs for chapter in arc["chapters"] for scene in chapter["scenes"]]


def played_scenes(arcs: list[dict]) -> list[dict]:
    """Scènes de l'aventure elle-même, sans celles des annexes."""
    return all_scenes([arc for arc in arcs if not arc.get("reference")])
