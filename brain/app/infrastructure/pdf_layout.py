"""Mise en page d'une page de PDF : ordre de lecture et rangées de tableau.

PyMuPDF rend les blocs de texte dans l'ordre où le PDF les dessine. C'est le plus souvent
l'ordre de lecture, mais pas toujours : sur 27 % des pages d'un corpus de 150 livres de jeu de
rôle (2026-11-13), au moins un bloc revient en arrière — pied de page dessiné avant le corps,
ou colonnes dessinées dans le désordre (bas de la colonne droite, puis bas de la gauche, puis
les hauts). Et les cellules d'un tableau sortent chacune sur sa ligne.

Ce module remet de l'ordre, sans rien changer au texte :
  1. les lignes placées à la même hauteur dans une même colonne sont les cellules d'une
     RANGÉE de tableau : elles sont réunies en une ligne, cellules séparées par CELL_SEPARATOR ;
  2. une page dont les blocs reviennent en arrière est relue colonne par colonne, de haut en
     bas, les blocs pleine largeur (titres, tableaux) séparant les bandes — seulement si ses
     colonnes sont nettes ; au moindre doute, elle garde l'ordre du PDF ;
  3. chaque ligne dit si elle est en HAUT ou en BAS de page (en-tête, pied, numéro de page).

Logique pure, sans PyMuPDF : elle ne voit que des boîtes et du texte.
"""
from __future__ import annotations

from dataclasses import dataclass, field

# Séparateur des cellules d'une rangée de tableau dans le texte d'une ligne.
CELL_SEPARATOR = " | "
# Hauteur (part de la page) des bandes d'en-tête et de pied de page.
EDGE_BAND = 0.07
# Marge latérale (part de la largeur) : une ligne qui y tient tout entière est un onglet de
# chapitre ou un repère de maquette, pas du texte.
SIDE_BAND = 0.05
# Un bloc « pleine largeur » occupe au moins cette part de la largeur du texte de la page.
WIDE_RATIO = 0.6
# Un bloc de cette taille est un paragraphe : ce sont eux qui dessinent les colonnes.
PARAGRAPH_CHARS = 150
# Les blocs plus courts ne comptent pas pour juger du désordre d'une page.
MIN_ORDER_CHARS = 40
# Écart horizontal minimal (points) entre deux cellules d'une rangée.
MIN_CELL_GAP = 3.0
# Dans une ligne, un blanc d'au moins cette largeur sépare deux cellules : MIN_SPAN_GAP points,
# ou SPAN_GAP_RATIO fois la taille des caractères (un espace entre deux mots en fait le quart).
MIN_SPAN_GAP = 12.0
SPAN_GAP_RATIO = 1.5
# Un bloc appartient à une colonne s'il y tient presque entier et ne déborde guère sur une autre.
COLUMN_FIT = 0.8
COLUMN_SPILL = 0.1
# Un blanc horizontal d'au moins cette part de la hauteur de page, commun à toutes les
# colonnes, sépare deux bandes (l'espace entre deux paragraphes est bien plus petit).
BAND_GAP = 0.03
# Un « grand titre » : un bloc court dont les caractères font au moins cette fois la taille du
# texte courant de la page.
TITLE_RATIO = 1.5
TITLE_CHARS = 80
# Une ligne plus grosse que le texte courant dans ce rapport est un intertitre, pas une cellule :
# deux intertitres à la même hauteur dans deux colonnes ne font pas une rangée de tableau.
SUBTITLE_RATIO = 1.25
# Deux rangées d'un même tableau se suivent de près (en tailles de caractères) et leurs
# premières cellules sont alignées (en points).
ROW_PITCH = 3.0
ROW_ALIGN = 6.0
# Blanc maximal (en tailles de caractères) entre deux cellules d'une rangée isolée.
LONE_ROW_GAP = 5.0
# Une page plus large que haute dans ce rapport est une double page : chaque moitié a ses titres.
SPREAD_RATIO = 1.2


@dataclass(frozen=True)
class LayoutLine:
    x0: float
    y0: float
    x1: float
    y1: float
    text: str
    size: float
    # Nombre de cellules réunies dans cette ligne (1 = ligne ordinaire).
    cells: int = 1


@dataclass(eq=False)  # deux blocs de même contenu restent deux blocs : comparaison par identité
class LayoutBlock:
    x0: float
    y0: float
    x1: float
    y1: float
    lines: list[LayoutLine] = field(default_factory=list)

    @property
    def chars(self) -> int:
        return sum(len(line.text) for line in self.lines)


@dataclass(frozen=True)
class PlacedLine:
    """Une ligne dans l'ordre de lecture. `block` : rang de son bloc dans la page ; `cells` :
    nombre de cellules réunies (1 = ligne ordinaire) ; `edge` : en haut ou en bas de page."""

    block: int
    text: str
    size: float
    edge: bool = False
    cells: int = 1


def _is_edge(y0: float, y1: float, height: float) -> bool:
    return y1 <= EDGE_BAND * height or y0 >= (1 - EDGE_BAND) * height


def _merge_intervals(intervals: list[tuple[float, float]]) -> list[tuple[float, float]]:
    """Réunit les intervalles qui se recouvrent : chaque résultat est une colonne."""
    out: list[tuple[float, float]] = []
    for left, right in sorted(intervals):
        if out and left < out[-1][1] - 1:
            out[-1] = (out[-1][0], max(out[-1][1], right))
        else:
            out.append((left, right))
    return out


def _columns(blocks: list[LayoutBlock], height: float) -> list[tuple[float, float]]:
    """Colonnes de la page, dessinées par ses paragraphes. Vide : pas de colonne repérable."""
    return _merge_intervals([
        (b.x0, b.x1) for b in blocks
        if b.chars >= PARAGRAPH_CHARS and not _is_edge(b.y0, b.y1, height)
    ])


def _column_of(line: LayoutLine, columns: list[tuple[float, float]]) -> int:
    center = (line.x0 + line.x1) / 2
    for rank, (left, right) in enumerate(columns):
        if left - 2 <= center <= right + 2:
            return rank
    return -1


def _gather_rows(blocks: list[LayoutBlock], height: float) -> list[LayoutBlock]:
    """Réunit les cellules d'une même rangée : des lignes à la même hauteur, côte à côte dans
    la même colonne. La rangée prend la place de sa cellule de gauche ; les blocs vidés de
    leurs lignes disparaissent."""
    columns = _columns(blocks, height)
    body = _body_size(blocks)
    entries = [
        (b, i, line) for b, block in enumerate(blocks) for i, line in enumerate(block.lines)
        if not _is_edge(line.y0, line.y1, height)
    ]
    # Rangées candidates : même colonne, bas de ligne à la même hauteur. Un seul balayage,
    # colonne par colonne et de haut en bas.
    # Un bloc d'une seule rangée (toutes ses lignes à la même hauteur) est une rangée ou une
    # cellule de tableau. Un bloc de plusieurs rangées est un paragraphe : ses lignes ne sont
    # jamais rapprochées de celles d'un autre bloc — un encadré voisin d'un tableau y laissait
    # des bouts de phrase.
    single_row = [
        max(line.y1 for line in block.lines) - min(line.y1 for line in block.lines)
        <= max(1.5, 0.3 * block.lines[0].size)
        for block in blocks
    ]

    def zone(block_rank: int, line: LayoutLine) -> int:
        """Zone où chercher les cellules voisines : la colonne de la ligne si son bloc est une
        rangée, sinon son seul bloc (cellules d'un même bloc, tableau hors des colonnes)."""
        subtitle = body > 0 and line.size >= SUBTITLE_RATIO * body
        column = (_column_of(line, columns) if columns else 0) if single_row[block_rank] and not subtitle else -1
        return column if column != -1 else -(block_rank + 2)

    keyed = sorted(((zone(b, line), line.y1, b, i, line) for b, i, line in entries), key=lambda e: (e[0], e[1]))
    groups: list[list[tuple[int, int, LayoutLine]]] = []
    current_zone, anchor = None, None
    for where, _, b, i, line in keyed:
        tolerance = max(1.5, 0.3 * line.size)
        same_row = (where == current_zone and anchor is not None
                    and abs(anchor.y1 - line.y1) <= tolerance and abs(anchor.y0 - line.y0) <= tolerance * 2)
        if not same_row:
            groups.append([])
            current_zone, anchor = where, line
        groups[-1].append((b, i, line))

    merged: dict[tuple[int, int], LayoutLine] = {}     # (bloc, ligne) de gauche → rangée
    removed: set[tuple[int, int]] = set()
    widened: dict[int, float] = {}
    rows = [sorted(cells, key=lambda c: c[2].x0) for cells in groups if len(cells) >= 2]
    for cells in rows:
        if any(right[2].x0 < left[2].x1 + MIN_CELL_GAP for left, right in zip(cells, cells[1:])):
            continue  # des lignes qui se chevauchent ne sont pas des cellules
        # Des lignes de blocs différents à la même hauteur sont une rangée si leurs cellules se
        # touchent presque, ou si le tableau continue. Éloignées et seules, ce sont deux bouts
        # de texte de deux colonnes (l'étiquette d'un sort à gauche, celle d'un autre à droite).
        if (len({b for b, _, _ in cells}) > 1 and not _close_cells(cells)
                and not any(_neighbour_rows(cells, other) for other in rows)):
            continue
        b, i, first = cells[0]
        texts = [c[2].text for c in cells]
        if len(cells) == 2 and len(texts[0]) <= 3 and all(c[2].cells == 1 for c in cells):
            # Une puce ou un numéro et son texte : une seule ligne ordinaire.
            text, count = f"{texts[0]} {texts[1]}", 1
        else:
            text, count = CELL_SEPARATOR.join(texts), sum(c[2].cells for c in cells)
        right = max(c[2].x1 for c in cells)
        merged[(b, i)] = LayoutLine(first.x0, min(c[2].y0 for c in cells), right,
                                    max(c[2].y1 for c in cells), text, first.size, count)
        widened[b] = max(widened.get(b, 0.0), right)
        removed.update((cb, ci) for cb, ci, _ in cells[1:])

    out: list[LayoutBlock] = []
    for b, block in enumerate(blocks):
        lines = [merged.get((b, i), line) for i, line in enumerate(block.lines) if (b, i) not in removed]
        if lines:
            out.append(LayoutBlock(block.x0, block.y0, max(block.x1, widened.get(b, 0.0)), block.y1, lines))
    return out


def _close_cells(row: list[tuple[int, int, LayoutLine]]) -> bool:
    """Cellules assez proches pour former une rangée à elles seules (« 15-16 | Texte »)."""
    return all(right[2].x0 - left[2].x1 <= LONE_ROW_GAP * max(left[2].size, right[2].size)
               for left, right in zip(row, row[1:]))


def _neighbour_rows(row: list[tuple[int, int, LayoutLine]], other: list[tuple[int, int, LayoutLine]]) -> bool:
    """Deux rangées voisines d'un même tableau : l'une près de l'autre, leurs deux premières
    cellules alignées (à gauche, à droite ou au centre : une colonne de nombres s'aligne à droite).
    Le titre d'un sort et son coût, sur une ligne, ne font pas un tableau avec les étiquettes
    de niveau des colonnes voisines."""
    if row is other:
        return False
    first, second = row[0][2], other[0][2]
    if not 0 < abs(first.y0 - second.y0) <= ROW_PITCH * max(first.size, second.size):
        return False

    def aligned(a: LayoutLine, b: LayoutLine) -> bool:
        return (abs(a.x0 - b.x0) <= ROW_ALIGN or abs(a.x1 - b.x1) <= ROW_ALIGN
                or abs((a.x0 + a.x1) - (b.x0 + b.x1)) <= 2 * ROW_ALIGN)

    return all(aligned(mine[2], theirs[2]) for mine, theirs in zip(row[:2], other[:2]))


def _goes_backward(blocks: list[LayoutBlock], width: float) -> bool:
    """La suite de blocs revient-elle en arrière ? Même colonne et plus haut, ou plus à gauche
    et plus haut. Passer à la colonne suivante (à droite, plus haut) est l'ordre normal."""
    for before, after in zip(blocks, blocks[1:]):
        overlap = min(before.x1, after.x1) - max(before.x0, after.x0)
        same_column = overlap > 0.5 * min(before.x1 - before.x0, after.x1 - after.x0)
        above = after.y1 <= before.y0 + 2
        left = after.x1 <= before.x0 + 0.02 * width
        if above and (same_column or left):
            return True
    return False


def _column_order(blocks: list[LayoutBlock], height: float) -> list[LayoutBlock] | None:
    """Ordre de lecture d'une page aux colonnes NETTES : les blocs pleine largeur, de haut en
    bas, séparent des bandes lues colonne par colonne, chaque colonne de haut en bas.

    Rend None dès que la page est ambiguë — pas de colonne dessinée par des paragraphes, ou un
    bloc à cheval sur deux colonnes, ou hors de toute colonne (encadré, note de marge, tableau
    posé ailleurs). Mieux vaut alors l'ordre du PDF qu'un ordre deviné : une double page à
    quatre colonnes, relue à tort, voyait ses colonnes entremêlées."""
    span = max(b.x1 for b in blocks) - min(b.x0 for b in blocks)
    wide = [b for b in blocks if b.x1 - b.x0 >= WIDE_RATIO * span]
    narrow = [b for b in blocks if b not in wide]
    columns = _merge_intervals([(b.x0, b.x1) for b in narrow if b.chars >= PARAGRAPH_CHARS])
    if not columns:
        return None
    by_column: list[list[LayoutBlock]] = [[] for _ in columns]
    for block in narrow:
        width = max(block.x1 - block.x0, 1.0)
        inside = [max(0.0, min(block.x1, right) - max(block.x0, left)) / width for left, right in columns]
        best = max(range(len(columns)), key=lambda rank: inside[rank])
        others = sum(inside) - inside[best]
        if inside[best] < COLUMN_FIT or others > COLUMN_SPILL:
            return None
        by_column[best].append(block)

    def band(top: float, bottom: float) -> list[LayoutBlock]:
        out: list[LayoutBlock] = []
        for members in by_column:
            out += sorted((b for b in members if top <= (b.y0 + b.y1) / 2 < bottom), key=lambda b: (b.y0, b.x0))
        return out

    # Les bandes sont séparées par les blocs pleine largeur, et par les grands blancs
    # horizontaux qui traversent toutes les colonnes : deux bandes de deux colonnes empilées
    # se lisent l'une après l'autre, pas colonne entière par colonne entière.
    cuts: list[tuple[float, LayoutBlock | None]] = [(b.y0, b) for b in wide]
    bottom = None
    for block in sorted(blocks, key=lambda b: b.y0):
        if bottom is not None and block.y0 - bottom >= BAND_GAP * height:
            cuts.append(((bottom + block.y0) / 2, None))
        bottom = block.y1 if bottom is None else max(bottom, block.y1)

    ordered: list[LayoutBlock] = []
    cursor = float("-inf")
    for y, separator in sorted(cuts, key=lambda cut: cut[0]):
        ordered += band(cursor, y)
        if separator is not None:
            ordered.append(separator)
        cursor = y
    return ordered + band(cursor, float("inf"))


def reading_order(blocks: list[LayoutBlock], width: float, height: float) -> list[LayoutBlock]:
    """Blocs dans l'ordre de lecture. Une page que le PDF rend déjà dans l'ordre n'est pas
    touchée. Une page dont le CORPS revient en arrière est relue colonne par colonne — si ses
    colonnes sont nettes (cf. _column_order) ; sinon elle garde l'ordre du PDF."""
    body = [b for b in blocks if not _is_edge(b.y0, b.y1, height)]
    if len(body) < 2 or not _goes_backward([b for b in body if b.chars >= MIN_ORDER_CHARS], width):
        return blocks
    ordered = _column_order(body, height)
    if ordered is None:
        return blocks
    top = [b for b in blocks if b not in body and b.y1 <= EDGE_BAND * height]
    bottom = [b for b in blocks if b not in body and b not in top]
    return top + ordered + bottom


def split_cells(spans: list[tuple[float, float, str]], size: float) -> list[str]:
    """Cellules d'une ligne : ses morceaux de texte (x0, x1, texte), séparés là où un grand
    blanc les écarte — plus qu'un espace entre deux mots. Une ligne ordinaire rend une seule
    cellule, tout comme une puce ou un numéro suivi de son texte."""
    gap = max(MIN_SPAN_GAP, SPAN_GAP_RATIO * size)
    cells: list[list[str]] = []
    previous_right: float | None = None
    for x0, x1, text in spans:
        if previous_right is None or x0 - previous_right >= gap:
            cells.append([])
        cells[-1].append(text)
        previous_right = x1
    texts = [" ".join("".join(parts).split()) for parts in cells]
    texts = [t for t in texts if t]
    if len(texts) == 2 and len(texts[0]) <= 3:
        return [f"{texts[0]} {texts[1]}"]
    return texts


def without_overprints(blocks: list[LayoutBlock]) -> list[LayoutBlock]:
    """Retire les lignes dessinées deux fois au même endroit.

    Pour épaissir un titre, certains PDF le dessinent deux fois, l'un sur l'autre : sans ce
    tri, le titre ressort doublé (« Notes Notes ») et ne correspond plus à la table des
    matières. Seule une ligne de même texte ET de même position est retirée."""
    seen: set[tuple[int, int, int, int, str]] = set()
    out: list[LayoutBlock] = []
    for block in blocks:
        kept: list[LayoutLine] = []
        for line in block.lines:
            key = (round(line.x0), round(line.y0), round(line.x1), round(line.y1), line.text)
            if key in seen:
                continue
            seen.add(key)
            kept.append(line)
        if len(kept) == len(block.lines):
            out.append(block)
        elif kept:
            out.append(LayoutBlock(block.x0, block.y0, block.x1, block.y1, kept))
    return out


def without_margin_tabs(blocks: list[LayoutBlock], width: float) -> list[LayoutBlock]:
    """Retire les lignes qui tiennent tout entières dans la marge de gauche ou de droite.

    Beaucoup de livres portent dans la marge un onglet au nom du chapitre (souvent écrit à la
    verticale) et son numéro : mêlés au texte, ils coupent les paragraphes de page en page."""
    if width <= 0:
        return blocks
    out: list[LayoutBlock] = []
    for block in blocks:
        kept = [line for line in block.lines
                if not (line.x1 <= SIDE_BAND * width or line.x0 >= (1 - SIDE_BAND) * width)]
        if len(kept) == len(block.lines):
            out.append(block)
        elif kept:
            out.append(LayoutBlock(block.x0, block.y0, block.x1, block.y1, kept))
    return out


def _body_size(blocks: list[LayoutBlock]) -> float:
    """Taille de caractères du texte courant : celle qui porte le plus de texte sur la page."""
    weight: dict[float, int] = {}
    for block in blocks:
        for line in block.lines:
            weight[line.size] = weight.get(line.size, 0) + len(line.text)
    return max(weight, key=lambda size: weight[size]) if weight else 0.0


def hoist_titles(blocks: list[LayoutBlock], width: float, height: float) -> list[LayoutBlock]:
    """Remet à sa place un grand titre dessiné après le texte qu'il coiffe.

    Certains PDF tracent d'abord le contenu d'une page, puis ses grands titres par-dessus : lus
    dans cet ordre, le titre arrive après son texte, qui se retrouve rangé sous le titre
    précédent (les sorts nécrotiques sous « Radiant Spells »). Un grand titre remonte donc
    devant les blocs qui le précèdent dans le PDF alors qu'ils sont SOUS lui dans la page, à
    son aplomb. On s'arrête au premier bloc qui est au-dessus de lui, ou qui barre la page.
    Dans une double page, un titre ne sort pas de sa moitié."""
    body = _body_size(blocks)
    if not body or width <= 0:
        return blocks
    spread = width >= SPREAD_RATIO * height
    out = list(blocks)
    for title in blocks:
        if _is_edge(title.y0, title.y1, height) or title.chars > TITLE_CHARS or not title.lines \
                or min(line.size for line in title.lines) < TITLE_RATIO * body:
            continue
        low, high = 0.0, width
        if spread:
            low, high = (0.0, width / 2) if (title.x0 + title.x1) / 2 < width / 2 else (width / 2, width)
        zone = [title.x0, title.x1]
        position = next(i for i, block in enumerate(out) if block is title)
        target = None
        for index in range(position - 1, -1, -1):
            other = out[index]
            if _is_edge(other.y0, other.y1, height):
                continue
            if other.x1 - other.x0 >= WIDE_RATIO * (high - low):
                break                                   # un bloc qui barre la page : une autre bande
            center = (other.x0 + other.x1) / 2
            if other.x1 <= zone[0] or other.x0 >= zone[1] or not low <= center <= high:
                continue                                # ailleurs dans la page
            # La boîte d'un gros titre déborde sous ses lettres : un bloc est « sous » le titre
            # dès qu'il commence sous son milieu.
            if other.y0 < (title.y0 + title.y1) / 2:
                break                                   # au-dessus du titre : il est à sa place
            target = index
            zone = [max(low, min(zone[0], other.x0)), min(high, max(zone[1], other.x1))]
        if target is not None:
            out.insert(target, out.pop(position))
    return out


def place_lines(blocks: list[LayoutBlock], width: float, height: float) -> list[PlacedLine]:
    """Lignes d'une page dans l'ordre de lecture, rangées de tableau réunies."""
    blocks = without_overprints(without_margin_tabs([b for b in blocks if b.lines], width))
    if not blocks:
        return []
    ordered = hoist_titles(reading_order(_gather_rows(blocks, height), width, height), width, height)
    out: list[PlacedLine] = []
    for rank, block in enumerate(ordered):
        for line in block.lines:
            out.append(PlacedLine(rank, line.text, line.size, _is_edge(line.y0, line.y1, height), line.cells))
    return out
