"""Règles en deux langues : détection de la langue d'un livre de règles et traduction de
ses sections (titre + contenu markdown) vers l'autre langue de l'application.

L'extraction reste FIDÈLE au livre (langue d'origine) ; la traduction produit la seconde
version. Les noms propres (lieux, personnages, divinités, sorts, objets nommés) sont
conservés tels quels. Un contenu long est traduit par morceaux coupés aux paragraphes,
pour rester sous les limites de sortie des modèles.
"""
from __future__ import annotations

import asyncio
import logging
import re
from dataclasses import dataclass, field
from typing import Any, AsyncIterator

from app.application.llm_json import load_json_object
from app.application.llm_retry import generate_with_retry
from app.application.streaming import HEARTBEAT_INTERVAL_SECONDS, with_heartbeat
from app.core.language import language_name
from app.domain.ports import LLMProvider, LLMProviderError

logger = logging.getLogger(__name__)

LANGUAGES = ("fr", "en")

# Sections traduites en même temps (fournisseur distant). Traduites l'une après l'autre,
# les sections d'un livre de 30 pages prenaient près d'une heure avec un modèle lent.
DEFAULT_CONCURRENCY = 3
# Durée maximale de la traduction. Au-delà, les sections restantes gardent le texte du livre.
BUDGET_SECONDS = 60 * 60
# Sections en échec à partir desquelles on n'en lance plus de nouvelles : le fournisseur est
# en panne ou saturé, insister ferait attendre pour rien.
MAX_FAILED_SECTIONS = 3

# Nombre de titres de section traduits par appel.
TITLES_PER_CALL = 40

# Taille maximale d'un morceau de contenu envoyé en traduction (caractères).
CHUNK_CHARS = 6000

_FR_WORDS = {"le", "la", "les", "des", "une", "est", "et", "du", "dans", "pour", "que", "qui",
             "sur", "avec", "vous", "votre", "sont", "pas", "par", "au", "aux", "ce", "cette", "il"}
_EN_WORDS = {"the", "and", "of", "to", "is", "in", "you", "your", "for", "with", "that", "are",
             "on", "as", "be", "this", "it", "an", "by", "or", "can", "if", "each", "when"}


def detect_language(text: str, default: str = "fr") -> str:
    """Langue dominante (« fr » ou « en ») par comptage de mots-outils ; `default` si indécis."""
    words = re.findall(r"[a-zàâçéèêëîïôûùüÿœ']+", (text or "").lower())
    fr = sum(1 for w in words if w in _FR_WORDS)
    en = sum(1 for w in words if w in _EN_WORDS)
    if fr == en:
        return default if default in LANGUAGES else "fr"
    return "fr" if fr > en else "en"


def other_languages(source: str) -> list[str]:
    return [lang for lang in LANGUAGES if lang != source]


def split_markdown(text: str, max_chars: int = CHUNK_CHARS) -> list[str]:
    """Coupe un markdown en morceaux ≤ max_chars, aux limites de paragraphes (puis de lignes)."""
    if len(text) <= max_chars:
        return [text]
    chunks: list[str] = []
    current = ""
    for para in re.split(r"(\n\s*\n)", text):
        if len(current) + len(para) <= max_chars:
            current += para
            continue
        if current.strip():
            chunks.append(current)
        current = ""
        while len(para) > max_chars:  # paragraphe géant : coupe aux lignes, sinon brutalement
            cut = para.rfind("\n", 0, max_chars)
            cut = cut if cut > 0 else max_chars
            chunks.append(para[:cut])
            para = para[cut:]
        current = para
    if current.strip():
        chunks.append(current)
    return chunks


# Termes de jeu courants (vocabulaire des jeux « 5e »), anglais → français. Un petit modèle
# les traduit au hasard (« WIS » → « SAGES », « Saving Throws » → « Sauvetages ») : on lui donne
# ceux que l'extrait contient. Les abréviations (en capitales, ou monnaies) sont cherchées
# telles quelles ; le reste sans tenir compte de la casse.
_GLOSSARY_EN_FR: tuple[tuple[str, str], ...] = (
    ("Armor Class", "Classe d'armure"), ("Hit Points", "Points de vie"), ("Speed", "Vitesse"),
    ("Saving Throws", "Jets de sauvegarde"), ("saving throw", "jet de sauvegarde"),
    ("Skills", "Compétences"), ("Senses", "Sens"), ("Languages", "Langues"), ("Challenge", "Puissance"),
    ("Damage Resistances", "Résistances aux dégâts"), ("Damage Immunities", "Immunités aux dégâts"),
    ("Damage Vulnerabilities", "Vulnérabilités aux dégâts"), ("Condition Immunities", "Immunités aux états"),
    ("passive Perception", "Perception passive"), ("darkvision", "vision dans le noir"),
    ("blindsight", "vision aveugle"), ("truesight", "vision véritable"),
    ("tremorsense", "perception des vibrations"),
    ("Legendary Actions", "Actions légendaires"), ("Reactions", "Réactions"), ("Multiattack", "Attaques multiples"),
    ("Melee Weapon Attack", "Attaque au corps à corps avec une arme"),
    ("Ranged Weapon Attack", "Attaque à distance avec une arme"),
    ("Melee Spell Attack", "Attaque de sort au corps à corps"),
    ("Ranged Spell Attack", "Attaque de sort à distance"),
    ("to hit", "au toucher"), ("reach", "allonge"), ("one target", "une cible"),
    ("Strength", "Force"), ("Dexterity", "Dextérité"), ("Wisdom", "Sagesse"), ("Charisma", "Charisme"),
    ("STR", "FOR"), ("DEX", "DEX"), ("CON", "CON"), ("INT", "INT"), ("WIS", "SAG"), ("CHA", "CHA"),
    ("AC", "CA"), ("DC", "DD"), ("HP", "PV"), ("XP", "PX"),
    ("gp", "po"), ("sp", "pa"), ("cp", "pc"),
    ("beast", "bête"), ("undead", "mort-vivant"), ("fiend", "fiélon"), ("fey", "fée"),
    ("construct", "créature artificielle"), ("monstrosity", "monstruosité"), ("ooze", "vase"),
    ("humanoid", "humanoïde"), ("unaligned", "non aligné"),
    ("lawful good", "loyal bon"), ("lawful neutral", "loyal neutre"), ("lawful evil", "loyal mauvais"),
    ("neutral good", "neutre bon"), ("neutral evil", "neutre mauvais"), ("chaotic good", "chaotique bon"),
    ("chaotic neutral", "chaotique neutre"), ("chaotic evil", "chaotique mauvais"),
    ("advantage", "avantage"), ("disadvantage", "désavantage"), ("short rest", "repos court"),
    ("long rest", "repos long"), ("proficiency bonus", "bonus de maîtrise"),
    ("spell slot", "emplacement de sort"), ("cantrip", "tour de magie"), ("Hit Dice", "dés de vie"),
    ("bonus action", "action bonus"), ("difficult terrain", "terrain difficile"),
    ("ability check", "test de caractéristique"), ("attack roll", "jet d'attaque"),
    ("temporary hit points", "points de vie temporaires"), ("requires attunement", "nécessite un lien"),
    ("Wondrous item", "Objet merveilleux"), ("very rare", "très rare"), ("uncommon", "peu commun"),
    ("legendary", "légendaire"),
    ("blinded", "aveuglé"), ("charmed", "charmé"), ("deafened", "assourdi"), ("frightened", "effrayé"),
    ("grappled", "agrippé"), ("incapacitated", "neutralisé"), ("paralyzed", "paralysé"),
    ("petrified", "pétrifié"), ("poisoned", "empoisonné"), ("prone", "à terre"), ("restrained", "entravé"),
    ("stunned", "étourdi"), ("unconscious", "inconscient"), ("exhaustion", "épuisement"),
    ("bludgeoning", "contondant"), ("piercing", "perforant"), ("slashing", "tranchant"),
    ("necrotic", "nécrotique"), ("psychic", "psychique"), ("thunder", "tonnerre"), ("lightning", "foudre"),
)
_GLOSSARIES: dict[tuple[str, str], tuple[tuple[str, str], ...]] = {
    ("en", "fr"): _GLOSSARY_EN_FR,
    ("fr", "en"): tuple((french, english) for english, french in _GLOSSARY_EN_FR),
}
# Nombre maximal de termes donnés pour un extrait : le prompt d'un petit modèle reste court.
GLOSSARY_TERMS = 45
_EXACT_CASE = frozenset({"gp", "sp", "cp", "po", "pa", "pc"})


def glossary(text: str, source: str, target: str, limit: int = GLOSSARY_TERMS) -> list[tuple[str, str]]:
    """Termes de jeu présents dans `text`, avec leur traduction attendue (dans l'ordre du
    glossaire, `limit` au plus). Liste vide pour un couple de langues sans glossaire."""
    found: list[tuple[str, str]] = []
    for term, translation in _GLOSSARIES.get((source, target), ()):
        exact = term.isupper() or term in _EXACT_CASE
        pattern = rf"(?<![^\W\d_]){re.escape(term)}(?![^\W\d_])"
        if re.search(pattern, text, 0 if exact else re.IGNORECASE):
            found.append((term, translation))
            if len(found) >= limit:
                break
    return found


def content_prompt(text: str, source: str, target: str) -> str:
    terms = glossary(text, source, target)
    block = ""
    if terms:
        block = ("Glossaire — pour ces termes de jeu, emploie EXACTEMENT la traduction indiquée :\n"
                 + "\n".join(f"- {term} → {translation}" for term, translation in terms) + "\n\n")
    return (
        f"Traduis cet extrait de livre de règles de jeu de rôle de la langue « {language_name(source)} » "
        f"vers la langue « {language_name(target)} ».\n\n"
        "Règles IMPÉRATIVES :\n"
        "- Conserve EXACTEMENT la mise en forme markdown (titres, listes, tableaux, gras).\n"
        "- Garde TELS QUELS les noms propres : lieux, personnages, divinités, peuples, sorts et "
        "objets nommés.\n"
        "- Garde TELS QUELS les nombres, les dés (2d6 + 3) et les unités : ne convertis rien.\n"
        "- Traduis les termes de jeu de façon cohérente (une même notion = un même mot).\n"
        "- Ne résume pas, n'ajoute rien, ne commente pas : renvoie UNIQUEMENT la traduction.\n\n"
        f"{block}"
        "Extrait :\n"
        f"{text}"
    )


def titles_prompt(titles: list[str], source: str, target: str) -> str:
    listing = "\n".join(f"- {t}" for t in titles)
    return (
        f"Traduis ces titres de sections d'un livre de règles de jeu de rôle de la langue "
        f"« {language_name(source)} » vers la langue « {language_name(target)} ». "
        "Garde les noms propres tels quels.\n"
        'Réponds UNIQUEMENT par un objet JSON : {"titles": {"titre d\'origine": "titre traduit", ...}}\n\n'
        f"{listing}"
    )


class RulesTranslator:
    """Traduit des sections de règles {titre: markdown} d'une langue vers une autre."""

    def __init__(self, llm: LLMProvider) -> None:
        self._llm = llm

    async def translate_titles(self, titles: list[str], source: str, target: str) -> dict[str, str]:
        """{titre d'origine: titre traduit} ; un titre non traduit garde son libellé d'origine."""
        out: dict[str, str] = {}
        # Par lots : un livre découpé par sa structure a des centaines de titres, trop pour
        # une seule réponse JSON d'un petit modèle.
        for start in range(0, len(titles), TITLES_PER_CALL):
            batch = titles[start:start + TITLES_PER_CALL]
            raw = await generate_with_retry(self._llm, titles_prompt(batch, source, target),
                                            output_format="json", temperature=0.2)
            parsed, _ = load_json_object(raw)
            mapping = parsed.get("titles") if isinstance(parsed, dict) else None
            for title in batch:
                value = mapping.get(title) if isinstance(mapping, dict) else None
                translated = str(value).strip() if isinstance(value, str) and value.strip() else title
                # Le séparateur des niveaux d'un titre (« Magic › Fire Spells ») reste le même.
                if " › " in title and " › " not in translated:
                    translated = translated.replace(" > ", " › ")
                out[title] = translated
        return out

    async def translate_content(self, text: str, source: str, target: str) -> str:
        """Traduit un contenu markdown (morceau par morceau s'il est long)."""
        if not text or not text.strip():
            return text
        parts = []
        for chunk in split_markdown(text):
            if not chunk.strip():
                parts.append(chunk)
                continue
            translated = await generate_with_retry(self._llm, content_prompt(chunk, source, target),
                                                   temperature=0.2)
            parts.append(translated.strip())
        return "\n\n".join(p for p in parts if p.strip())


def unique_titles(titles: dict[str, str]) -> dict[str, str]:
    """Évite deux sections traduites sous le même titre (sinon l'une écraserait l'autre)."""
    seen: dict[str, int] = {}
    out: dict[str, str] = {}
    for original, translated in titles.items():
        count = seen.get(translated, 0)
        seen[translated] = count + 1
        out[original] = translated if count == 0 else f"{translated} ({count + 1})"
    return out


@dataclass
class TranslatedRules:
    """Règles dans la langue cible, dans l'ordre du livre.

    `untranslated` liste les titres (d'origine) des sections qui n'ont pas pu être traduites :
    elles figurent dans `sections` avec leur titre et leur texte d'origine, pour que la
    version traduite reste complète.
    """

    sections: dict[str, str]
    untranslated: list[str] = field(default_factory=list)


def _free_key(key: str, taken: dict[str, str]) -> str:
    """`key`, ou `key (2)`, `key (3)`… si une section porte déjà ce titre."""
    if key not in taken:
        return key
    n = 2
    while f"{key} ({n})" in taken:
        n += 1
    return f"{key} ({n})"


async def translate_sections(
    translator: RulesTranslator,
    sections: dict[str, str],
    source: str,
    target: str,
    *,
    concurrency: int = DEFAULT_CONCURRENCY,
    budget_seconds: float = BUDGET_SECONDS,
    heartbeat_seconds: float = HEARTBEAT_INTERVAL_SECONDS,
    with_titles: bool = True,
    labels: dict[str, str] | None = None,
) -> AsyncIterator[tuple[str, Any]]:
    """Traduit des sections {titre: markdown} et rend compte de l'avancement.

    `with_titles=False` : les clés ne sont pas des titres à traduire mais de simples repères
    (scènes d'une campagne, dont les noms restent ceux du livre) ; `labels` donne alors le
    libellé de chacune pour les messages d'avancement.

    Émet ('status', message) à chaque section terminée, ('heartbeat', None) tant que rien ne
    se termine, puis ('result', TranslatedRules).

    - Les sections sont traduites `concurrency` à la fois.
    - Une section en échec garde son titre et son texte d'origine ; au bout de
      MAX_FAILED_SECTIONS échecs on n'en lance plus de nouvelles.
    - Passé `budget_seconds`, les traductions en cours sont abandonnées de la même façon.

    Lève LLMProviderError si les titres ne peuvent pas être traduits (premier appel : le
    fournisseur ne répond pas) ou si aucune section n'a pu l'être.
    """
    titles = list(sections)
    if not titles:
        yield ("result", TranslatedRules({}))
        return
    total = len(titles)
    label = language_name(target)
    loop = asyncio.get_running_loop()
    started = loop.time()
    deadline = started + budget_seconds
    logger.info("Traduction des règles (%s → %s) : %s section(s), %s à la fois.",
                source, target, total, max(1, concurrency))

    mapping: dict[str, str] = {}
    if with_titles:
        yield ("status", f"Traduction ({label}) des titres…")
        async for kind, payload in with_heartbeat(
                translator.translate_titles(titles, source, target), interval=heartbeat_seconds):
            if kind == "heartbeat":
                yield ("heartbeat", None)
            elif kind == "result":
                mapping = unique_titles(payload)

    semaphore = asyncio.Semaphore(max(1, concurrency))
    failures: list[str] = []

    async def translate_one(title: str) -> tuple[str, str | None]:
        async with semaphore:
            if len(failures) >= MAX_FAILED_SECTIONS:
                return title, None
            try:
                return title, await translator.translate_content(sections[title], source, target)
            except LLMProviderError as exc:
                failures.append(str(exc))
                logger.warning("Traduction (%s) de la section « %s » impossible : %s", target, title, exc)
                return title, None

    tasks = [asyncio.ensure_future(translate_one(title)) for title in titles]
    translated: dict[str, str] = {}
    finished = 0
    out_of_time = False
    try:
        pending: set[asyncio.Future] = set(tasks)
        while pending:
            remaining = deadline - loop.time()
            if remaining <= 0:
                out_of_time = True
                break
            done, pending = await asyncio.wait(
                pending, timeout=min(heartbeat_seconds, remaining), return_when=asyncio.FIRST_COMPLETED)
            if not done:
                yield ("heartbeat", None)
                continue
            last = ""
            for task in done:
                title, text = task.result()
                finished += 1
                last = title
                # Une réponse vide pour un texte non vide n'est pas une traduction.
                if text is not None and (text.strip() or not sections[title].strip()):
                    translated[title] = text
            yield ("status", f"Traduction ({label}) : {finished}/{total} — {(labels or {}).get(last, last)}")
    finally:
        for task in tasks:
            if not task.done():
                task.cancel()
    # Laisse les traductions abandonnées se défaire (appels au fournisseur refermés).
    await asyncio.gather(*tasks, return_exceptions=True)

    untranslated = [title for title in titles if title not in translated]
    elapsed = int(loop.time() - started)
    if not translated:
        if out_of_time:
            reason = "temps imparti dépassé"
        else:
            reason = failures[-1] if failures else "aucune réponse exploitable"
        raise LLMProviderError(f"aucune section n'a pu être traduite ({reason})")

    out: dict[str, str] = {}
    for title in titles:
        if title in translated:
            out[_free_key(mapping.get(title, title), out)] = translated[title]
        else:
            out[_free_key(title, out)] = sections[title]
    logger.info("Traduction des règles (%s → %s) terminée en %ss : %s section(s) traduite(s), %s non traduite(s)%s.",
                source, target, elapsed, len(translated), len(untranslated),
                " (temps imparti dépassé)" if out_of_time else "")
    yield ("result", TranslatedRules(out, untranslated))
