"""Prompt de proposition d'un modèle de fiche (PJ, PNJ, ennemi) à partir des règles.

Le Core envoie les sections de règles utiles (déjà choisies et bornées en taille) ; ce
module ne fait que formuler le prompt. La fiche est une liste de champs typés que le MJ
relit avant de les ajouter : seule source autorisée = les extraits fournis, rien n'est
inventé ni emprunté à un autre jeu.
"""
from app.core.language import language_name

# Types qu'un champ proposé peut prendre (les autres types de l'appli — image, tableau —
# ne se déduisent pas des règles).
ALLOWED_TYPES = ("TEXT", "NUMBER", "KEY_VALUE_LIST")

_SHEETS: dict[str, tuple[str, str]] = {
    "character": (
        "PERSONNAGE JOUEUR",
        "Ce qu'un joueur note sur sa feuille : son identité de jeu (classe, métier, origine… "
        "si le jeu en a), ses caractéristiques, ses jauges (points de vie…), ses compétences, "
        "son équipement, ses capacités.",
    ),
    "npc": (
        "PERSONNAGE NON-JOUEUR",
        "Une fiche COURTE : ce que les règles demandent pour faire jouer un PNJ (valeurs de jeu "
        "simplifiées, attitude, rôle). Les champs purement narratifs (apparence, motivation) "
        "existent en général déjà : ne les propose que si les règles les nomment. Ne recopie ni la "
        "fiche d'une créature ou d'un monstre, ni la feuille complète d'un personnage joueur : si les "
        "règles ne disent rien de particulier sur les PNJ, renvoie une liste vide.",
    ),
    "enemy": (
        "ENNEMI (créature, adversaire)",
        "Le bloc de statistiques de combat tel que les règles le présentent : défense, points de "
        "vie, attaques, capacités spéciales, faiblesses, butin… Le niveau est déjà géré par "
        "l'application.",
    ),
}


def sheet_label(sheet: str) -> str:
    """Nom lisible de la fiche (pour le prompt et les messages)."""
    return _SHEETS.get(sheet, _SHEETS["character"])[0]


def sheet_template_prompt(sheet: str, system_name: str, sections: dict[str, str],
                          existing_fields: list[str], language: str) -> str:
    """Construit le prompt. `sections` = {titre → règles} ; `existing_fields` = noms déjà en place."""
    label, guidance = _SHEETS.get(sheet, _SHEETS["character"])
    rules = "\n\n".join(
        f"### {title.strip()}\n{content.strip()}"
        for title, content in (sections or {}).items()
        if isinstance(content, str) and content.strip()
    )
    existing = "\n".join(f"- {name.strip()}" for name in existing_fields or [] if name and name.strip())
    existing_block = (
        "\nChamps DÉJÀ présents dans la fiche (ne les repropose pas, même sous un autre nom) :\n"
        f"{existing}\n" if existing else ""
    )
    system = system_name.strip() if system_name and system_name.strip() else "ce jeu"
    return (
        f"Tu aides un MJ à préparer la fiche de {label} du jeu de rôle « {system} » dans une "
        "application de préparation de parties.\n"
        "Une fiche est une liste de CHAMPS que le MJ remplira ensuite pour chaque fiche.\n"
        f"{guidance}\n\n"
        "Types de champ disponibles :\n"
        '- "TEXT" : texte libre (classe, historique, équipement, capacités…).\n'
        '- "NUMBER" : UNE valeur numérique (niveau, points de vie, défense…).\n'
        '- "KEY_VALUE_LIST" : une liste FIXE de lignes ayant chacune une valeur (caractéristiques, '
        'compétences, jets de sauvegarde…). "labels" donne ces lignes, dans l\'ordre des règles.\n\n'
        "Extraits des règles (SEULE source autorisée) :\n"
        f"{rules}\n"
        f"{existing_block}\n"
        "Règles IMPÉRATIVES :\n"
        "- Réponds UNIQUEMENT par un objet JSON valide, sans texte autour.\n"
        '- Format exact : {"fields": [{"name": "nom du champ", "type": "KEY_VALUE_LIST", '
        '"labels": ["ligne 1", "ligne 2"], "source": "titre de la section"}, '
        '{"name": "nom du champ", "type": "NUMBER", "labels": [], "source": "titre de la section"}]}\n'
        "- Ne propose QUE des champs que les extraits décrivent. N'invente rien et n'importe pas "
        'les habitudes d\'un autre jeu. Si les extraits ne décrivent pas cette fiche, renvoie {"fields": []}.\n'
        "- Reprends les termes EXACTS des règles, y compris pour nommer un groupe : si le jeu appelle "
        "ses caractéristiques « Traits » ou ses compétences « Savoir-faire », le champ porte ce nom.\n"
        '- "labels" : uniquement pour KEY_VALUE_LIST, de 2 à 30 lignes ; liste vide pour les autres types.\n'
        '- "source" : le titre EXACT de la section d\'où vient le champ.\n'
        "- N'inclus ni le nom, ni le portrait, ni les images : l'application les gère déjà.\n"
        "- De 5 à 20 champs, du plus important au moins important. Regroupe : UNE liste pour un "
        "groupe de valeurs de même nature, plutôt qu'un champ par valeur.\n"
        f"- Noms de champs et lignes en {language_name(language)}, en gardant les termes propres au jeu.\n"
        "Renvoie maintenant le JSON."
    )
