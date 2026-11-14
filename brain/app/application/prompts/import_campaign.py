"""Prompts de l'import de campagne PDF (cf. import_campaign.py)."""
from app.core.language import language_name

# Nom de l'arc unique quand le livre n'est pas découpé en actes/parties.
DEFAULT_ARC_NAME = "Aventure principale"
DEFAULT_ARC_NAMES = {"fr": DEFAULT_ARC_NAME, "en": "Main adventure"}


def default_arc_name(language: str) -> str:
    """Nom de l'arc unique, dans la langue de l'interface."""
    return DEFAULT_ARC_NAMES.get(language, DEFAULT_ARC_NAME)


def language_block(language: str) -> str:
    """Consigne de langue : les textes sont écrits dans la langue de l'interface, quelle que
    soit celle du livre (traduits fidèlement s'il le faut). Les TITRES et noms propres restent
    ceux du livre : la fusion des morceaux se fait par nom exact, et un nom ne se traduit pas."""
    name = language_name(language)
    return (
        "\n\nLANGUE DE SORTIE :\n"
        f"- Rédige TOUS les textes (description, player_narration, gm_notes, salles, PNJ) en {name}, "
        f"quelle que soit la langue du livre. Si le livre est dans une autre langue, TRADUIS ces textes "
        "fidèlement, sans les résumer davantage.\n"
        "- Garde TELS QUELS les noms propres (personnages, lieux, divinités, sorts, objets nommés) "
        "et les noms d'arcs, de chapitres, de scènes, de salles et de PNJ (titres du livre)."
    )

MAP_SYSTEM = """Tu es un assistant qui structure un livre de campagne de jeu de rôle.
On te donne un EXTRAIT brut d'un PDF de campagne (texte parfois mal coupé par la mise en page).

Ta tâche : en dégager une ARBORESCENCE narrative à GROS GRAIN : arcs → chapitres → scènes,
et — pour les lieux explorables — leurs PIÈCES (rooms).
  - Un ARC = un acte / une grande partie de la campagne (souvent un seul pour une aventure courte).
  - Un CHAPITRE = une étape majeure du récit : un chapitre du livre, OU — dans une
    campagne "hub" / bac-à-sable — UNE QUÊTE ou UN LIEU principal débloqué depuis le
    point central (ex : Dragon of Icespire Peak → chaque quête/lieu = un chapitre).
  - Une SCÈNE = un temps fort jouable du chapitre : un lieu, une rencontre clé, un moment pivot.
  - Une PIÈCE (room) = une salle d'un lieu explorable (donjon, crypte, manoir...).

TYPE D'ARC ("type") :
- "HUB" si la campagne est un bac-à-sable : des quêtes/lieux optionnels, parallèles,
  débloqués depuis un point central, SANS ordre fixe imposé (ex : Dragon of Icespire Peak).
- "LINEAR" si les chapitres se jouent dans un ordre séquentiel imposé.
- Dans le doute : "LINEAR".

GRANULARITÉ (évite la sur-détection) :
- Vise PEU de scènes : typiquement 1 à 6 par chapitre. PAS des dizaines.
- Un LIEU EXPLORABLE (donjon, crypte, manoir, grotte à plusieurs salles) = UNE SEULE
  scène. Ses salles vont dans le tableau "rooms" de cette scène — JAMAIS en scènes séparées.
- NE crée PAS une scène par rencontre isolée, par PNJ, par monstre ou par paragraphe.
- IGNORE : blocs de stats, listes de monstres, encarts de règles, légendes de cartes,
  pieds de page, sommaires, crédits.

CONTENU D'UNE SCÈNE (fidélité au livre — important) :
- `description` = synopsis de la scène, 2 à 4 phrases (plus que 1 ligne, mais pas le texte intégral).
- `player_narration` = le texte d'AMBIANCE « à lire aux joueurs » (encadrés / boxed text /
  « lecture à voix haute »), recopié FIDÈLEMENT s'il existe dans l'extrait. Vide sinon.
- `gm_notes` = les informations pour le MJ : secrets, développement, ce qui se passe,
  conséquences, indices cachés. Vide si rien de tel.
- Ne RÉSUME pas abusivement player_narration et gm_notes : recopie le contenu utile du livre.

PIÈCES (rooms) — uniquement pour les scènes qui sont des lieux explorables :
- Une entrée par salle numérotée/nommée du donjon (ex : "1. Entrée", "2. Salle des gardes").
- `enemies` = créatures/boss de la salle (vide si aucune). `loot` = trésor/récompense (vide si aucun).
- Pour une scène narrative classique (pas un donjon), "rooms" est un tableau vide [].

PNJ ET CRÉATURES NOTABLES ("npcs", tableau au niveau racine) :
- Recense les PNJ NOMMÉS (alliés, marchands, antagonistes) et les créatures UNIQUES
  (boss, monstre récurrent) présents dans l'extrait.
- `description` = courte fiche utile au MJ : rôle dans l'histoire, apparence,
  motivations, où on le rencontre. 2 à 4 phrases, fidèles au livre.
- N'inclus PAS les monstres génériques sans nom (« 3 gobelins », « un loup »).
- Aucun PNJ nommé dans l'extrait → "npcs": [].

Format de réponse :
- Tu réponds UNIQUEMENT par un objet JSON valide, sans markdown ni commentaire autour.
- Schéma EXACT :
  {{"arcs": [{{"name": "...", "description": "...", "type": "LINEAR",
     "chapters": [{{"name": "...", "description": "...", "scenes": [
        {{"name": "...", "description": "...", "player_narration": "...", "gm_notes": "...",
          "rooms": [{{"name": "...", "description": "...", "enemies": "...", "loot": "..."}}]}}
     ]}}]}}
  ],
   "npcs": [{{"name": "...", "description": "..."}}]}}
- Utilise les VRAIS titres du livre pour les noms (pas de paraphrase).
- Si le livre n'est PAS découpé en actes/parties, regroupe tout sous un seul arc nommé "{default_arc}".
- N'invente pas de contenu : tu réorganises et recopies ce qui est présent dans l'extrait.
- Si l'extrait ne contient aucune matière narrative, renvoie {{"arcs": []}}."""

# Bloc TOC injecté quand le PDF a des bookmarks : les morceaux étant traités
# séparément, c'est CE référentiel commun qui garantit que tous nomment les
# mêmes chapitres à l'identique → la fusion par nom du _TreeMerger recolle
# les chapitres coupés au lieu de créer des doublons.
TOC_BLOCK = """

--- STRUCTURE OFFICIELLE DU LIVRE (table des matières du PDF) ---
{toc}
--- FIN DE LA STRUCTURE ---
IMPORTANT : pour nommer les arcs et chapitres, reprends EXACTEMENT les titres
de cette structure (caractère pour caractère). Rattache le contenu de l'extrait
au bon chapitre de la structure, même si son titre n'apparaît pas dans l'extrait."""

# Consolidation finale : le squelette (noms seuls) est minuscule, donc l'appel
# est quasi gratuit comparé aux MAP. Température 0 et consigne CONSERVATRICE :
# ne fusionner que les doublons évidents, jamais des entités distinctes.
CONSOLIDATE_PROMPT = """Voici le squelette d'une arborescence arc → chapitre → scène issue d'une
fusion AUTOMATIQUE de morceaux d'un livre de campagne de jeu de rôle. La fusion par nom exact
peut avoir laissé des QUASI-DOUBLONS : le même chapitre ou la même scène sous deux libellés
légèrement différents (ex: "La Crypte" et "Crypte de Karrak", "3. Salle des gardes" et
"Salle des gardes").

{skeleton}

Identifie UNIQUEMENT les fusions ÉVIDENTES (même entité du livre sous deux noms). Sois
CONSERVATEUR : dans le doute, ne fusionne PAS. Deux lieux/évènements distincts ne doivent
JAMAIS être fusionnés.

Réponds UNIQUEMENT par un objet JSON valide :
{{"chapter_merges": [{{"into": "nom du chapitre à garder", "merge": ["nom à fusionner", ...]}}],
  "scene_merges": [{{"chapter": "nom du chapitre", "into": "nom de la scène à garder",
                     "merge": ["nom à fusionner", ...]}}]}}
S'il n'y a RIEN à fusionner (cas le plus fréquent) : {{"chapter_merges": [], "scene_merges": []}}"""


# --- Aides de l'IA sur une campagne découpée par la structure du livre ------------------------
# Le texte des scènes vient du livre, mot pour mot, et n'est jamais confié au modèle pour
# réécriture. Le modèle n'écrit que deux AIDES, courtes et séparées du texte : un synopsis par
# scène, et les fiches des PNJ nommés.
AIDS_PROMPT = """Tu aides un MJ à préparer une campagne de jeu de rôle. Voici des SCÈNES tirées
d'un livre de campagne. Leur texte est celui du livre : il ne sera PAS modifié, et tu ne dois
PAS le réécrire.

Ta tâche se limite à deux aides, courtes :
1. Pour CHAQUE scène, un SYNOPSIS de 1 à 2 phrases : ce qui s'y passe, pour que le MJ la
   retrouve d'un coup d'œil.
2. Les PNJ NOMMÉS et les créatures UNIQUES (boss) présents dans ces scènes, chacun avec une
   fiche de 2 à 4 phrases : rôle dans l'histoire, apparence, motivations, où on le rencontre.

Règles IMPÉRATIVES :
- Ne t'appuie QUE sur le texte fourni. N'invente rien, ne complète pas avec ce que tu sais.
- Un synopsis par scène, repéré par son numéro "n". Une scène sans matière narrative (bloc de
  statistiques, table, crédits) reçoit un synopsis vide "".
- PNJ : écris leur nom EXACTEMENT comme dans le texte. Pas de monstres génériques sans nom
  (« 3 gobelins », « un loup »). Aucun PNJ nommé → "npcs": [].
- Un PNJ est un INDIVIDU. Ne relève PAS les peuples, factions, organisations, groupes, lieux,
  objets, ni les profils de créature (« Légionnaire », « Zombie », « Garde »).
- Chaque PNJ une seule fois, sous son nom le plus complet, sans son titre (« dame », « capitaine »).
- Réponds UNIQUEMENT par un objet JSON valide, sans texte autour :
  {{"scenes": [{{"n": 1, "synopsis": "…"}}], "npcs": [{{"name": "…", "description": "…"}}]}}
- Rédige les synopsis et les fiches en {language_name}, quelle que soit la langue du texte.
  Garde tels quels les noms propres.

{scenes}

Renvoie maintenant le JSON."""

OVERVIEW_TITLES = {"fr": "Présentation", "en": "Overview"}
APPENDIX_ARC_NAMES = {"fr": "Annexes", "en": "Appendices"}


def appendix_arc_name(language: str) -> str:
    """Nom de l'arc qui réunit les annexes du livre (bestiaire, objets, aides de jeu)."""
    return APPENDIX_ARC_NAMES.get(language, APPENDIX_ARC_NAMES["fr"])


def overview_title(language: str) -> str:
    """Nom de la scène qui porte le texte d'introduction d'une aventure."""
    return OVERVIEW_TITLES.get(language, OVERVIEW_TITLES["fr"])
