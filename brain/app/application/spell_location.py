"""Relevé de sorts : le modèle DÉSIGNE les sorts, le code RECOPIE leur description.

Le texte d'un livre de règles fait autorité : la description d'un sort ne doit pas être
réécrite par une IA, même « recopiée » — un petit modèle traduit, résume ou saute des mots
(mesuré le 2026-11-13 : 18 sorts sur 18 écartés d'un morceau parce que le modèle les avait
traduits). Ici le modèle ne rend que ce qu'il sait faire sans se tromper — le nom du sort, son
niveau, son école, et les premiers mots de son bloc — et ce module retrouve le bloc dans le
texte : la description est la tranche du livre qui va du nom du sort au sort suivant.

Logique pure : aucun appel au modèle ici.
"""
from __future__ import annotations

import re
from dataclasses import dataclass, field

# Longueur maximale du passage cité (le début de la description), que le Core vérifie.
EXCERPT_CHARS = 160
_LEADING = " \t:—–-·|"


@dataclass(frozen=True)
class LocatedSpell:
    name: str
    level: str
    school: str
    description: str
    excerpt: str
    values: dict[str, str] = field(default_factory=dict)


def _text(value: object) -> str:
    """Texte d'une valeur renvoyée par le modèle (un nombre arrive parfois en nombre)."""
    if isinstance(value, bool) or value is None:
        return ""
    if isinstance(value, (str, int, float)):
        return str(value).strip()
    return ""


def _find(text: str, wanted: str) -> tuple[int, int] | None:
    """Première occurrence de `wanted` dans `text` (début, fin), aux espaces puis à la casse
    près : le modèle recopie parfois un retour à la ligne en espace, ou change une majuscule."""
    words = wanted.split()
    if not words:
        return None
    pattern = r"\s+".join(re.escape(word) for word in words)
    match = re.search(pattern, text) or re.search(pattern, text, re.IGNORECASE)
    return match.span() if match else None


def _line_start(text: str, position: int) -> int:
    return text.rfind("\n", 0, position) + 1


def _excerpt(description: str) -> str:
    """Début de la description, sur sa première ligne : le passage que le Core retrouve dans
    le texte envoyé."""
    first = next((line.strip() for line in description.splitlines() if line.strip()), "")
    first = first.lstrip("#>*- ").strip() or first
    if len(first) <= EXCERPT_CHARS:
        return first
    cut = first.rfind(" ", 0, EXCERPT_CHARS)
    return first[:cut if cut > 0 else EXCERPT_CHARS]


_SCHOOL_IN_TITLE = (
    re.compile(r"^(?P<school>.+?)\s+spells?$", re.IGNORECASE),                               # « Fire Spells »
    re.compile(r"^(?:sorts?|sortil[eè]ges?)\s+(?:de la |de l['’]|de |du |des |d['’])?(?P<school>.+)$",
               re.IGNORECASE),                                                               # « Sorts de feu »
)


def school_from_title(section_title: str) -> str:
    """École que nomme le titre de la section (« Magic › Fire Spells » → « Fire »), ou ''."""
    last = section_title.split("›")[-1].strip()
    for pattern in _SCHOOL_IN_TITLE:
        match = pattern.match(last)
        if match:
            school = match.group("school").strip()
            return school[:1].upper() + school[1:]
    return ""


def locate_spells(entries: object, text: str, section_title: str = "") -> list[LocatedSpell]:
    """Sorts désignés par le modèle, avec leur description reprise du texte.

    Un sort dont le modèle ne donne pas l'école prend celle que nomme le titre de la section.

    `entries` : la liste renvoyée par le modèle, des objets {name, level, school, values, start}.
    Un sort dont le nom ne figure pas dans le texte est écarté (inventé, traduit, ou venu d'un
    autre jeu), de même qu'un sort seulement cité, sans texte après son nom."""
    if not isinstance(entries, list):
        return []
    found: list[tuple[int, int, dict]] = []   # (début du bloc, fin du nom, entrée)
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        name = _text(entry.get("name"))
        if not name:
            continue
        # Le nom est cherché à partir des premiers mots du bloc quand le modèle les donne :
        # un sort cité plus haut dans le texte (dans une liste, un sommaire) n'est pas son bloc.
        start = _find(text, _text(entry.get("start")))
        name_span = None
        if start is not None:
            after = _find(text[start[0]:], name)
            if after is not None and after[0] <= 200:
                name_span = (start[0] + after[0], start[0] + after[1])
        if name_span is None:
            name_span = _find(text, name)
            start = None
        if name_span is None:
            continue
        block_start = _line_start(text, start[0] if start is not None else name_span[0])
        found.append((block_start, name_span[1], entry))

    found.sort(key=lambda item: item[0])
    fallback_school = school_from_title(section_title)
    out: list[LocatedSpell] = []
    seen: set[str] = set()
    for position, (block_start, name_end, entry) in enumerate(found):
        name = _text(entry.get("name"))
        if name.lower() in seen:
            continue
        block_end = next((nxt[0] for nxt in found[position + 1:] if nxt[0] > block_start), len(text))
        description = text[name_end:max(name_end, block_end)].strip().lstrip(_LEADING).strip()
        if not description:
            continue
        values = entry.get("values")
        seen.add(name.lower())
        out.append(LocatedSpell(
            name=name,
            level=_text(entry.get("level")),
            school=_text(entry.get("school")) or fallback_school,
            description=description,
            excerpt=_excerpt(description),
            values={str(k).strip(): _text(v) for k, v in values.items() if str(k).strip() and _text(v)}
            if isinstance(values, dict) else {},
        ))
    return out
