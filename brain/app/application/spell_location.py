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
# Le Core écarte un sort dont le passage cité fait moins de 25 caractères utiles. Une première
# ligne plus courte que ce seuil (« 1 Action », « Rituel ») est donc prolongée par les suivantes.
MIN_EXCERPT_CHARS = 40
_LEADING = " \t:—–-·|"
# Ce qui précède le nom dans son bloc (sa ligne de niveau : « TIER 1 », « Tour de magie ») est
# gardé en tête de la description, tant que c'est court.
_PREFIX_CHARS = 80
# Ligne de niveau placée juste au-dessus du nom d'un sort.
_LEVEL_LINE = re.compile(
    r"^(?:tier|niveau|level|lvl|rang|rank|cercle|circle|cantrip|tours? de magie|sorts? mineurs?)\b",
    re.IGNORECASE)
_LEVEL_LINE_CHARS = 40
# Un objet magique se reconnaît à sa rareté, donnée dès le début de son texte (« Very rare
# flask », « Flacon très rare ») : un sort n'en a pas.
_RARITY = re.compile(
    r"\b(?:common|uncommon|rare|very rare|legendary|artifact|commune?s?|peu commune?s?|tr[eè]s rares?"
    r"|l[ée]gendaires?|art[ée]fact)\b", re.IGNORECASE)
_RARITY_WITHIN = 40
# Un « nom » qui n'est qu'un niveau : la ligne d'un tableau (prix des parchemins par niveau).
_LEVEL_NAME = re.compile(
    r"^(?:(?:sorts?|spells?)\s+(?:de\s+|du\s+|of\s+)?)?"
    r"(?:tier|niveau|level|lvl|rang|rank|cercle|circle|cantrips?|tours? de magie|sorts? mineurs?)\b"
    r"(?:\s*\d+)?(?:\s+(?:spells?|sorts?))?\s*$",
    re.IGNORECASE)
_HEADING = re.compile(r"^#{2,4}\s+(.+?)\s*$", re.MULTILINE)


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
    """Début de la description : le passage que le Core retrouve dans le texte envoyé.

    C'est sa première ligne — prolongée par les suivantes tant qu'elle est trop courte pour
    faire foi (« 1 Action » ne prouve rien, « 1 Action Reaction: When an enemy… » si). Les
    lignes sont réunies par une espace : le Core compare aux espaces près."""
    lines = [line.strip() for line in description.splitlines() if line.strip()]
    if not lines:
        return ""
    excerpt = lines[0].lstrip("#>*- ").strip() or lines[0]
    for line in lines[1:]:
        if len(excerpt) >= MIN_EXCERPT_CHARS:
            break
        excerpt = f"{excerpt} {line}"
    if len(excerpt) <= EXCERPT_CHARS:
        return excerpt
    cut = excerpt.rfind(" ", 0, EXCERPT_CHARS)
    return excerpt[:cut if cut > 0 else EXCERPT_CHARS]


def _level_line_above(text: str, line_start: int) -> int:
    """Début du bloc d'un sort dont le nom ouvre la ligne `line_start` : la ligne de niveau
    placée juste au-dessus (« TIER 1 », « CANTRIP », « Tour de magie ») en fait partie."""
    above = text[:line_start].rstrip()
    start = above.rfind("\n") + 1
    line = above[start:].strip()
    if not line or len(line) > _LEVEL_LINE_CHARS or line.startswith(("#", "|", "-")):
        return line_start
    return start if _LEVEL_LINE.match(line) else line_start


def _level_from(prefix: str) -> str:
    """Niveau que donne la ligne placée au-dessus du nom : « TIER 2, AOE » → « 2 »,
    « CANTRIP » → « Cantrip », « TOUR DE MAGIE » → « Tour de magie ». '' si ce n'en est pas une."""
    line = prefix.splitlines()[0].strip() if prefix.strip() else ""
    match = _LEVEL_LINE.match(line)
    if not match:
        return ""
    number = re.search(r"\d+", line)
    if number:
        return number.group()
    label = match.group(0)          # « TOUR DE MAGIE UTILITÉ DE FEU » → « Tour de magie »
    return label[:1].upper() + label[1:].lower()


def _is_item(description: str) -> bool:
    """Le texte est-il celui d'un objet magique (rareté annoncée d'emblée) plutôt que d'un sort ?"""
    first = next((line for line in description.splitlines() if line.strip()), "")
    return bool(_RARITY.search(first[:_RARITY_WITHIN]))


_SCHOOL_IN_TITLE = (
    re.compile(r"^(?P<school>.+?)\s+spells?$", re.IGNORECASE),                               # « Fire Spells »
    re.compile(r"^(?:sorts?|sortil[eè]ges?)\s+(?:de la |de l['’]|de |du |des |d['’])?(?P<school>.+)$",
               re.IGNORECASE),                                                               # « Sorts de feu »
)


def school_from_title(section_title: str) -> str:
    """École que nomme le titre de la section (« Magic › Fire Spells » → « Fire »), ou ''."""
    # « › » sépare les niveaux d'un titre ; un titre traduit par l'IA porte parfois « > ».
    last = re.split(r"[›>]", section_title)[-1].strip()
    for pattern in _SCHOOL_IN_TITLE:
        match = pattern.match(last)
        if match:
            school = match.group("school").strip()
            return school[:1].upper() + school[1:]
    return ""


def unclaimed_headings(text: str, spells: list[LocatedSpell]) -> list[str]:
    """Intertitres du texte qu'aucun sort relevé ne nomme : dans une section de sorts, ce sont
    ceux que le modèle a laissés de côté."""
    names = [spell.name.casefold() for spell in spells]
    return [heading for heading in _HEADING.findall(text)
            if not any(name in heading.casefold() for name in names)]


def named_by_a_heading(entries: object, headings: list[str]) -> list[dict]:
    """Entrées du modèle dont le nom est celui d'un de ces intertitres."""
    folded = [heading.casefold() for heading in headings]
    return [entry for entry in entries if isinstance(entry, dict)
            and len(_text(entry.get("name"))) >= 3
            and any(_text(entry.get("name")).casefold() in heading for heading in folded)
            ] if isinstance(entries, list) else []


def locate_spells(entries: object, text: str, section_title: str = "") -> list[LocatedSpell]:
    """Sorts désignés par le modèle, avec leur description reprise du texte.

    Un sort dont le modèle ne donne pas l'école prend celle que nomme le titre de la section.

    `entries` : la liste renvoyée par le modèle, des objets {name, level, school, values, start}.
    Un sort dont le nom ne figure pas dans le texte est écarté (inventé, traduit, ou venu d'un
    autre jeu), de même qu'un sort seulement cité, sans texte après son nom, et qu'un objet
    magique (son texte s'ouvre sur sa rareté)."""
    if not isinstance(entries, list):
        return []
    found: list[tuple[int, int, int, dict]] = []   # (début du bloc, début du nom, fin du nom, entrée)
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        name = _text(entry.get("name"))
        if not name or _LEVEL_NAME.match(name):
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
        if start is None:
            block_start = _level_line_above(text, block_start)
        found.append((block_start, name_span[0], name_span[1], entry))

    found.sort(key=lambda item: item[0])
    fallback_school = school_from_title(section_title)
    out: list[LocatedSpell] = []
    seen: set[str] = set()
    for position, (block_start, name_start, name_end, entry) in enumerate(found):
        name = _text(entry.get("name"))
        if name.lower() in seen:
            continue
        block_end = next((nxt[0] for nxt in found[position + 1:] if nxt[0] > block_start), len(text))
        body = text[name_end:max(name_end, block_end)].strip().lstrip(_LEADING).strip()
        if not body or _is_item(body):
            continue
        # Ce qui précède le nom dans son bloc — sa ligne de niveau — ouvre la description.
        prefix = text[block_start:name_start].strip().strip("#").strip()
        description = f"{prefix}\n\n{body}" if prefix and len(prefix) <= _PREFIX_CHARS else body
        values = entry.get("values")
        seen.add(name.lower())
        out.append(LocatedSpell(
            name=name,
            # Le niveau se lit d'abord sur la ligne de niveau du livre : elle fait foi. À
            # défaut, c'est celui que donne le modèle.
            level=_level_from(prefix) or _text(entry.get("level")),
            school=_text(entry.get("school")) or fallback_school,
            description=description,
            # Le passage cité part de ce qui suit le nom : dans le livre, le nom sépare la
            # ligne de niveau du reste, et le Core cherche un passage d'un seul tenant.
            excerpt=_excerpt(body),
            values={str(k).strip(): _text(v) for k, v in values.items() if str(k).strip() and _text(v)}
            if isinstance(values, dict) else {},
        ))
    return out
