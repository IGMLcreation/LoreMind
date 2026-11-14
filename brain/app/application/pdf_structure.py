"""Découpage d'un livre par la structure que son PDF porte déjà — sans IA.

Un livre mis en page par un éditeur dit lui-même où commencent ses sections, de deux façons :
  A. ses SIGNETS (table des matières intégrée au PDF) ;
  B. ses TITRES, écrits nettement plus gros que le corps du texte.
On suit les signets quand il y en a assez ; les titres repérés affinent ce que les signets ne
détaillent pas, ou les remplacent quand le PDF n'en a pas. Sans l'un ni l'autre (scan passé à
l'OCR, texte tout de la même taille), ce module rend « none » et l'appelant passe par l'IA.

Mesuré le 2026-11-13 sur 159 livres de jeu de rôle : 82 % découpés sans section trop grosse,
en 2 secondes par livre, et les titres repérés retrouvent 93 % des signets (médiane).

Le texte n'est jamais réécrit : chaque section est une tranche du livre, dans l'ordre de
lecture. Seule la mise en forme change — lignes d'un même paragraphe recollées, mots coupés
en fin de ligne réunis, intertitres en `###`, puces en listes, en-têtes et numéros de page
retirés.

Logique pure : elle ne voit que des `TextLine` et des `TocEntry`, pas PyMuPDF.
"""
from __future__ import annotations

import collections
import re
import unicodedata
from dataclasses import dataclass, field

from app.domain.models import ExtractedDocument, TextLine, TocEntry

# Un titre de section est écrit nettement plus gros que le corps du texte…
HEADING_RATIO = 1.25
# …un intertitre, un peu plus gros : il reste dans le contenu, en `####`.
SUBHEADING_RATIO = 1.12
MAX_TITLE_CHARS = 90
# Taille visée d'une section : au-delà, un chapitre est rendu par ses sous-sections, et une
# section sans sous-section est coupée en parties. Assez court pour être lu d'une traite et
# fourni d'un bloc à une IA, même avec une petite fenêtre de contexte.
MAX_SECTION_CHARS = 12_000
# En-deçà, le texte d'introduction d'un chapitre découpé rejoint sa première sous-section.
MIN_OWN_CHARS = 200
PATH_SEPARATOR = " › "
# Un titre de section reprend au plus ses trois derniers niveaux (« Chapitre › Section › Partie »).
MAX_PATH_PARTS = 3

BOOKMARKS = "bookmarks"
HEADINGS = "headings"
NONE = "none"

_BULLETS = "•▪●◦■"
# Séparateur des cellules d'une rangée de tableau dans le texte d'une ligne (cf. TextLine.cells).
CELL_SEPARATOR = " | "
_SENTENCE_END = ".!?:;…»”\")"


@dataclass(frozen=True)
class StructureSplit:
    """Résultat du découpage. `method` : BOOKMARKS, HEADINGS ou NONE (aucune structure)."""

    method: str
    sections: dict[str, str] = field(default_factory=dict)
    heading_count: int = 0


@dataclass(frozen=True)
class OutlineNode:
    """Un nœud de l'arbre du livre. `text` : son texte propre, avant sa première sous-section
    (markdown, repris du livre). `page` : 1-based."""

    title: str
    level: int
    page: int
    text: str
    children: tuple["OutlineNode", ...] = ()

    @property
    def chars(self) -> int:
        """Taille du texte du nœud et de tous ses descendants."""
        return len(self.text) + sum(child.chars for child in self.children)


@dataclass(frozen=True)
class BookOutline:
    """Arbre du livre. `method` : BOOKMARKS, HEADINGS ou NONE ; `preamble` : ce qui précède
    le premier titre (couverture, crédits)."""

    method: str
    preamble: str = ""
    nodes: tuple[OutlineNode, ...] = ()


@dataclass
class _Heading:
    index: int   # première ligne du titre (ou de sa page, si le titre n'y est pas retrouvé)
    end: int     # première ligne du contenu
    level: int
    title: str
    page: int


@dataclass
class _Node:
    heading: _Heading
    own: tuple[int, int] = (0, 0)       # lignes de son texte propre, avant sa 1re sous-section
    children: list["_Node"] = field(default_factory=list)


# Ligne d'un sommaire imprimé : un titre, des points de conduite, un numéro de page.
_LEADERS = re.compile(r"(\S)\1{5,}\s*\d{1,4}\b")
# Numéro de page seul, parfois entre barres ou tirets : « 12 », « /11 », « - 12 - ».
_PAGE_NUMBER = re.compile(r"[/|–—-]?\s*\d{1,4}\s*[/|–—-]?")
# Titre courant accolé au numéro de page : « 4/Grimmsgate », « Introduction /3 ».
_RUNNING_HEAD = re.compile(r"\d{1,4}\s*/\s*\D.{0,50}|\D.{0,50}?(?:\s*/\s*\d{1,4})+")


def _fold(text: str) -> str:
    """Comparaison tolérante : sans accents, casse, ni ponctuation."""
    text = unicodedata.normalize("NFD", text)
    text = "".join(c for c in text if unicodedata.category(c) != "Mn").lower()
    return re.sub(r"[^a-z0-9]+", " ", text).strip()


# Caractères invisibles que certains éditeurs glissent dans leurs titres et leurs signets.
_INVISIBLE = re.compile("[\u200b\u200c\u200d\u2060\ufeff]")


def _title(text: str) -> str:
    """Titre sans caractères invisibles ni espaces en trop."""
    return " ".join(_INVISIBLE.sub("", text).split())


def _plain(text: str) -> str:
    """Texte d'une ligne sans séparateurs de cellules : un titre écrit en gros est un titre,
    même si un grand blanc le coupe en deux (« Flame Dart      1 Action »)."""
    return text.replace(CELL_SEPARATOR, " ")


def _has_word(text: str) -> bool:
    return bool(re.search(r"[^\W\d_]{2}", text))


def _body_size(lines: list[TextLine]) -> float:
    """Taille de caractères du corps du texte : celle qui porte le plus de texte."""
    weights: collections.Counter = collections.Counter()
    for line in lines:
        if line.size > 0:
            weights[line.size] += len(line.text)
    return weights.most_common(1)[0][0] if weights else 0.0


# Un en-tête, un pied de page ou un numéro de page se trouve parmi les toutes premières ou
# toutes dernières lignes de sa page.
_PAGE_EDGE_LINES = 3


def _noise(lines: list[TextLine], page_count: int) -> set[int]:
    """Lignes qui ne sont pas du texte du livre : lignes d'un sommaire imprimé, numéros de
    page, en-têtes et pieds de page (le même texte court répété de page en page).

    Numéros et en-têtes ne sont retirés qu'en HAUT ou en BAS de page : un libellé répété au
    fil du texte (« Actions », « Armor Class » dans un bestiaire) ou un nombre dans un
    tableau font partie du livre."""
    # L'extracteur dit quelles lignes sont en haut ou en bas de page. S'il ne le dit pour
    # aucune (pages passées à l'OCR, autre extracteur), on prend les premières et dernières
    # lignes de chaque page.
    edges = {i for i, line in enumerate(lines) if line.edge}
    if not edges:
        by_page: dict[int, list[int]] = collections.defaultdict(list)
        for i, line in enumerate(lines):
            by_page[line.page].append(i)
        for indices in by_page.values():
            edges.update(indices[:_PAGE_EDGE_LINES])
            edges.update(indices[-_PAGE_EDGE_LINES:])

    where: dict[str, set[int]] = collections.defaultdict(set)
    for i in edges:
        if len(lines[i].text) <= 60:
            where[_fold(lines[i].text)].add(lines[i].page)
    threshold = max(4, page_count * 0.15)
    repeated = {key for key, pages in where.items() if key and len(pages) >= threshold}

    out: set[int] = set()
    for i, line in enumerate(lines):
        text = line.text.strip()
        if _LEADERS.search(text):
            out.add(i)
        elif i in edges and (_PAGE_NUMBER.fullmatch(text) or (len(text) <= 60 and _fold(text) in repeated)):
            out.add(i)
        elif i in edges and line.cells == 1 and len(text) <= 60 and _RUNNING_HEAD.fullmatch(text):
            out.add(i)
    return out


def _font_headings(lines: list[TextLine], noise: set[int], body: float) -> list[_Heading]:
    """Titres repérés à la taille des caractères, sur trois niveaux au plus."""
    if not body:
        return []
    candidates = [
        (i, line) for i, line in enumerate(lines)
        if i not in noise and line.size >= body * HEADING_RATIO
        and 2 < len(line.text) <= MAX_TITLE_CHARS and _has_word(line.text)
    ]
    # Un titre écrit sur plusieurs lignes (« GARDEN OF » / « DEATH ») n'en fait qu'un.
    merged: list[tuple[int, int, TextLine]] = []  # (première ligne, dernière ligne, titre)
    for i, line in candidates:
        if merged:
            first, last, title = merged[-1]
            if (title.page == line.page and title.size == line.size and i - last <= 1
                    and len(title.text) + len(line.text) < MAX_TITLE_CHARS):
                merged[-1] = (first, i, TextLine(title.page, title.block, f"{title.text} {line.text}", title.size))
                continue
        merged.append((i, i, line))

    counts = collections.Counter(title.size for _, _, title in merged)
    # Une taille vue une seule fois est un titre de couverture ou un ornement, pas un niveau.
    sizes = sorted((size for size, n in counts.items() if n >= 2), reverse=True) or sorted(counts, reverse=True)
    level_of = {size: min(rank + 1, 3) for rank, size in enumerate(sizes)}
    return [_Heading(first, last + 1, level_of[title.size], _title(_plain(title.text)), title.page)
            for first, last, title in merged if title.size in level_of]


def _bookmark_headings(toc: list[TocEntry], lines: list[TextLine], page_count: int) -> list[_Heading]:
    """Signets du PDF, placés sur la ligne qui porte leur titre — sinon au début de leur page."""
    first_of_page: dict[int, int] = {}
    for i, line in enumerate(lines):
        first_of_page.setdefault(line.page, i)
    pages_with_text = sorted(first_of_page)
    out: list[_Heading] = []
    for entry in toc:
        title = _title(entry.title)
        page = max(0, entry.page - 1)
        if not title or page >= page_count:
            continue
        start = first_of_page.get(page)
        if start is None:
            # Page sans texte (illustration pleine page) : la section commence à la suivante.
            later = [p for p in pages_with_text if p > page]
            if not later:
                continue
            start = first_of_page[later[0]]
        index, end = start, start
        wanted = _fold(title)
        if wanted:
            for i in range(start, len(lines)):
                if lines[i].page > page + 1:
                    break
                here = _fold(lines[i].text)
                if not here:
                    continue
                if here == wanted or (len(here) > 3 and wanted.startswith(here + " ")) or here.startswith(wanted + " "):
                    index, end = i, i + 1
                    # Titre sur plusieurs lignes : les suivantes complètent le signet.
                    joined = here
                    while end < len(lines) and len(joined) < len(wanted):
                        more = _fold(lines[end].text)
                        if not more or not wanted.startswith(f"{joined} {more}"):
                            break
                        joined = f"{joined} {more}"
                        end += 1
                    break
        out.append(_Heading(index, end, entry.level, title, page))
    out.sort(key=lambda h: (h.index, h.level))
    return out


def _combine(marks: list[_Heading], fonts: list[_Heading]) -> list[_Heading]:
    """Signets, détaillés par les titres repérés qu'ils ne couvrent pas déjà."""
    if not marks:
        return fonts
    deepest = max(h.level for h in marks)
    covered = {i for h in marks for i in range(h.index, max(h.end, h.index + 1))}
    known = {(h.page, _fold(h.title)) for h in marks}
    extra = [
        _Heading(h.index, h.end, deepest + h.level, h.title, h.page) for h in fonts
        if h.index not in covered and (h.page, _fold(h.title)) not in known
    ]
    return sorted(marks + extra, key=lambda h: (h.index, h.level))


def _tree(headings: list[_Heading], line_count: int) -> list[_Node]:
    """Arbre des sections. Le texte propre d'un nœud s'arrête à son premier descendant."""
    # Deux titres sur la même ligne : le plus haut placé dans la hiérarchie l'emporte.
    unique: list[_Heading] = []
    for heading in headings:
        if unique and unique[-1].index == heading.index and unique[-1].end > unique[-1].index:
            continue
        unique.append(heading)
    roots: list[_Node] = []
    stack: list[_Node] = []
    for position, heading in enumerate(unique):
        stop = unique[position + 1].index if position + 1 < len(unique) else line_count
        node = _Node(heading, (min(heading.end, stop), stop))
        while stack and stack[-1].heading.level >= heading.level:
            stack.pop()
        (stack[-1].children if stack else roots).append(node)
        stack.append(node)
    return roots


class _Renderer:
    """Met en forme des tranches de lignes en markdown, sans rien réécrire."""

    def __init__(self, lines: list[TextLine], noise: set[int], body: float) -> None:
        self._lines = lines
        self._noise = noise
        self._body = body

    def text(self, start: int, stop: int) -> str:
        paragraphs: list[str] = []
        current: list[str] = []
        key: tuple[int, int] | None = None

        def flush() -> None:
            if current:
                paragraphs.append(_join_lines(current))
                current.clear()

        rows: list[list[str]] = []

        def flush_rows() -> None:
            if rows:
                paragraphs.extend(_tables(rows))
                rows.clear()

        for i in range(start, stop):
            if i in self._noise:
                continue
            line = self._lines[i]
            text = line.text.strip()
            if not text:
                continue
            if line.cells > 1 and not self._is_subheading(line):
                # Rangée de tableau : ses voisines la rejoignent dans le même tableau.
                flush()
                rows.append([cell.strip() for cell in text.split(CELL_SEPARATOR)])
                key = None
                continue
            flush_rows()
            if self._is_subheading(line):
                flush()
                paragraphs.append(f"#### {_plain(text)}")
                key = None
                continue
            bullet = text[0] in _BULLETS
            if (line.page, line.block) != key or bullet:
                flush()
            key = (line.page, line.block)
            current.append(f"- {text[1:].strip()}" if bullet else text)
        flush()
        flush_rows()

        # Un paragraphe coupé par un changement de colonne ou de page est recollé.
        merged: list[str] = []
        for paragraph in paragraphs:
            if merged and _continues(merged[-1], paragraph):
                merged[-1] = _glue(merged[-1], paragraph)
            else:
                merged.append(paragraph)
        return "\n\n".join(merged)

    def _is_subheading(self, line: TextLine) -> bool:
        return (self._body > 0 and line.size >= self._body * SUBHEADING_RATIO
                and len(line.text) <= MAX_TITLE_CHARS and _has_word(line.text)
                and not line.text.rstrip().endswith((".", ",", ";")))

    def node(self, node: _Node, depth: int = 0) -> str:
        """Un nœud entier : son texte, puis ses sous-sections sous des intertitres."""
        parts = [self.text(*node.own)]
        for child in node.children:
            marker = "###" if depth == 0 else "####"
            parts.append(f"{marker} {child.heading.title}")
            parts.append(self.node(child, depth + 1))
        return "\n\n".join(part for part in parts if part.strip())

    def raw_chars(self, node: _Node) -> int:
        total = sum(len(self._lines[i].text) for i in range(*node.own) if i not in self._noise)
        return total + sum(self.raw_chars(child) for child in node.children)


def _join_lines(parts: list[str]) -> str:
    out = parts[0]
    for part in parts[1:]:
        out = _glue(out, part)
    return out


# Tirets de fin de ligne : trait d'union, tiret typographique (U+2010), tiret insécable (U+2011).
_HYPHENS = ("-", "\u2010", "\u2011")


def _glue(before: str, after: str) -> str:
    """Recolle deux bouts de texte, en réunissant un mot coupé en fin de ligne.

    « atta- » / « quer » → « attaquer » ; un nom composé coupé à son tiret le garde :
    « Trois- » / « Doigts » → « Trois-Doigts »."""
    if before.endswith("\u00ad"):
        return before[:-1] + after
    if before.endswith(_HYPHENS) and len(before) > 1 and before[-2].isalpha():
        if after[:1].islower():
            return before[:-1] + after
        if after[:1].isupper():
            return before + after
    return f"{before} {after}"


def _tables(rows: list[list[str]]) -> list[str]:
    """Rangées de tableau qui se suivent → tableaux markdown. Des rangées de même largeur font
    un tableau (la première en donne les titres de colonnes) ; une rangée isolée reste une
    ligne, ses cellules séparées par un tiret."""
    out: list[str] = []
    start = 0
    while start < len(rows):
        end = start + 1
        while end < len(rows) and len(rows[end]) == len(rows[start]):
            end += 1
        run = rows[start:end]
        if len(run) == 1:
            out.append(" — ".join(run[0]))
        else:
            width = len(run[0])
            body = ["| " + " | ".join(cells) + " |" for cells in run]
            out.append("\n".join([body[0], "|" + " --- |" * width, *body[1:]]))
        start = end
    return out


def _continues(previous: str, following: str) -> bool:
    if previous.startswith(("#", "|")) or following.startswith(("#", "- ", "|")):
        return False
    return previous[-1:] not in _SENTENCE_END and following[:1].islower()


def _parts(markdown: str, limit: int) -> list[str]:
    """Coupe un texte trop long en parties, entre deux paragraphes (de préférence avant un
    intertitre). Un texte qui tient reste entier."""
    if len(markdown) <= limit * 1.5:
        return [markdown]
    count = max(2, round(len(markdown) / limit))
    target = len(markdown) / count
    parts: list[str] = []
    current: list[str] = []
    size = 0
    for paragraph in markdown.split("\n\n"):
        heading = paragraph.startswith("#")
        if current and len(parts) < count - 1 and (size >= target or (heading and size >= target * 0.7)):
            parts.append("\n\n".join(current))
            current, size = [], 0
        current.append(paragraph)
        size += len(paragraph) + 2
    if current:
        parts.append("\n\n".join(current))
    return parts


class _Sections:
    """Sections dans l'ordre du livre, titres uniques."""

    def __init__(self, limit: int) -> None:
        self._limit = limit
        self.out: dict[str, str] = {}

    def add(self, path: list[str], markdown: str) -> None:
        markdown = markdown.strip()
        if not markdown:
            return
        title = PATH_SEPARATOR.join(path[-MAX_PATH_PARTS:])
        parts = _parts(markdown, self._limit)
        for number, part in enumerate(parts, start=1):
            name = title if len(parts) == 1 else f"{title} ({number}/{len(parts)})"
            self.out[self._free(name)] = part

    def _free(self, title: str) -> str:
        if title not in self.out:
            return title
        n = 2
        while f"{title} ({n})" in self.out:
            n += 1
        return f"{title} ({n})"


def _analyse(doc: ExtractedDocument) -> tuple[str, list[_Node], _Renderer, int, int] | None:
    """Structure du livre : (méthode, arbre des sections, rendu du texte, fin du préambule,
    nombre de titres). None quand le PDF n'a pas assez de signets ni de titres repérables, ou
    que l'extracteur n'a pas fourni ses lignes."""
    lines = doc.lines
    if not lines:
        return None
    page_count = doc.page_count
    noise = _noise(lines, page_count)
    body = _body_size(lines)
    fonts = _font_headings(lines, noise, body)
    marks = _bookmark_headings(doc.toc, lines, page_count)
    enough = max(3, page_count // 40)
    if len(marks) >= enough:
        method, headings = BOOKMARKS, _combine(marks, fonts)
    elif len(fonts) >= enough:
        method, headings = HEADINGS, fonts
    else:
        return None

    roots = _tree(headings, len(lines))
    # Un seul signet coiffe tout le livre (« Cover ») : ce sont ses enfants, les chapitres.
    # Son texte propre (la couverture) rejoint le préambule.
    front_stop = roots[0].heading.index if roots else 0
    while len(roots) == 1 and len(roots[0].children) >= 2:
        front_stop = roots[0].own[1]
        roots = roots[0].children
    return method, roots, _Renderer(lines, noise, body), front_stop, len(headings)


def split_by_structure(
    doc: ExtractedDocument,
    *,
    preamble_title: str = "Préambule",
    max_section_chars: int = MAX_SECTION_CHARS,
) -> StructureSplit:
    """Découpe `doc` par ses signets et ses titres. `method == NONE` quand le PDF n'a pas assez
    de structure (ou que l'extracteur n'a pas fourni ses lignes) : rien n'est alors rendu."""
    analysis = _analyse(doc)
    if analysis is None:
        return StructureSplit(NONE)
    method, roots, renderer, front_stop, heading_count = analysis
    sections = _Sections(max_section_chars)

    def emit(node: _Node, path: list[str], intro: str = "") -> None:
        if not node.children or renderer.raw_chars(node) <= max_section_chars:
            sections.add(path, "\n\n".join(p for p in (intro, renderer.node(node)) if p))
            return
        # Chapitre trop gros : il est rendu par ses sous-sections. Son introduction devient
        # une section à part si elle a de la matière, sinon elle ouvre la première sous-section.
        own = "\n\n".join(p for p in (intro, renderer.text(*node.own)) if p)
        carry = ""
        if len(own) >= MIN_OWN_CHARS:
            sections.add(path, own)
        else:
            carry = own
        for position, child in enumerate(node.children):
            emit(child, [*path, child.heading.title], carry if position == 0 else "")

    preamble = renderer.text(0, front_stop)
    carry = ""
    if len(preamble) >= MIN_OWN_CHARS:
        sections.add([preamble_title], preamble)
    else:
        carry = preamble
    for position, root in enumerate(roots):
        emit(root, [root.heading.title], carry if position == 0 else "")

    if not sections.out:
        return StructureSplit(NONE)
    return StructureSplit(method, sections.out, heading_count)


def book_outline(doc: ExtractedDocument) -> BookOutline:
    """L'arbre du livre tel que son PDF le donne : chapitres, sections, sous-sections, chacun
    avec son texte propre. `method == NONE` quand le PDF n'a pas assez de structure."""
    analysis = _analyse(doc)
    if analysis is None:
        return BookOutline(NONE)
    method, roots, renderer, front_stop, _ = analysis

    def build(node: _Node) -> OutlineNode:
        return OutlineNode(node.heading.title, node.heading.level, node.heading.page + 1,
                           renderer.text(*node.own), tuple(build(child) for child in node.children))

    return BookOutline(method, renderer.text(0, front_stop), tuple(build(root) for root in roots))


def outline_text(node: OutlineNode, depth: int = 0) -> str:
    """Texte entier d'un nœud : le sien, puis ses sous-sections sous des intertitres."""
    parts = [node.text]
    for child in node.children:
        parts.append(f"{'###' if depth == 0 else '####'} {child.title}")
        parts.append(outline_text(child, depth + 1))
    return "\n\n".join(part for part in parts if part.strip())
