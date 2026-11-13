"""Prompts de l'entraînement aux règles : série de situations, puis comparaison d'une réponse.

Le MJ apprend son système en tranchant des situations tirées de ses propres scènes. Le
Core envoie les sections de règles utiles (déjà choisies et bornées) et un résumé des
scènes ; ce module ne fait que formuler les prompts.

Deux principes tiennent toute la fonction :
  - le corrigé cite les règles MOT POUR MOT : le Core vérifie que l'extrait se retrouve
    dans la section envoyée, et écarte la situation sinon ;
  - le modèle ne lance aucun dé et ne calcule rien : il dit quelle règle s'applique.
"""
from app.core.language import language_name

# Verdicts possibles d'une comparaison (relayés tels quels au Core).
VERDICTS = ("right", "partial", "off")


def _rules_block(sections: dict[str, str]) -> str:
    return "\n\n".join(
        f"### {title.strip()}\n{content.strip()}"
        for title, content in (sections or {}).items()
        if isinstance(content, str) and content.strip()
    )


def _system_label(system_name: str) -> str:
    return system_name.strip() if system_name and system_name.strip() else "ce jeu"


def rule_drills_prompt(system_name: str, sections: dict[str, str], scenes: list[dict],
                       count: int, avoid: list[str], language: str) -> str:
    """Prompt d'une série. `scenes` = [{"name", "kind", "text"}] (peut être vide)."""
    scene_lines = []
    for index, scene in enumerate(scenes or [], start=1):
        name = str(scene.get("name") or "").strip() or f"Scène {index}"
        kind = str(scene.get("kind") or "").strip()
        text = str(scene.get("text") or "").strip()
        head = f"[{index}] {name}" + (f" ({kind})" if kind else "")
        scene_lines.append(f"{head}\n{text}" if text else head)
    if scene_lines:
        scenes_block = (
            "Scènes du scénario (le décor des situations ; elles ne contiennent AUCUNE règle) :\n"
            + "\n\n".join(scene_lines) + "\n\n"
            "Chaque situation se passe dans UNE de ces scènes et reprend ce qui s'y trouve "
            '(lieu, personnages, adversaires). "scene" = le numéro entre crochets de cette scène.\n'
        )
    else:
        scenes_block = (
            "Aucune scène n'est fournie : imagine des situations typiques d'une partie de ce "
            'jeu, et mets "scene" à 0.\n'
        )
    avoided = "\n".join(f"- {s.strip()}" for s in avoid or [] if s and s.strip())
    avoid_block = (
        "\nSituations DÉJÀ posées (propose autre chose, sur d'autres règles si possible) :\n"
        f"{avoided}\n" if avoided else ""
    )
    return (
        f"Tu prépares un entraînement pour un MJ qui apprend les règles du jeu de rôle "
        f"« {_system_label(system_name)} » avant de le faire jouer.\n"
        f"Écris {count} situations de table. Dans chacune, un joueur tente quelque chose, ou "
        "quelque chose arrive aux personnages, et le MJ doit décider quelle règle s'applique. "
        "Le MJ répondra de mémoire, puis lira ton corrigé.\n\n"
        "Extraits des règles (SEULE source autorisée pour les règles) :\n"
        f"{_rules_block(sections)}\n\n"
        f"{scenes_block}"
        f"{avoid_block}\n"
        "Règles IMPÉRATIVES :\n"
        "- Réponds UNIQUEMENT par un objet JSON valide, sans texte autour.\n"
        '- Format exact : {"drills": [{"scene": 1, "situation": "…", "section": "titre de la '
        'section", "excerpt": "…", "ruling": "…"}]}\n'
        '- "situation" : 2 ou 3 phrases concrètes sur ce qui se passe à la table (un joueur annonce '
        "une action, un adversaire agit, un danger se déclenche), puis une question courte. N'y "
        "donne ni la règle ni la réponse, et ne nomme pas la valeur ou le jet à utiliser. Ce n'est "
        "pas une question de cours : ne demande pas quelle caractéristique consulter ni comment "
        "une valeur se calcule en général.\n"
        "- Adresse-toi directement au MJ, à la deuxième personne (« vous » en français), dans la "
        "question comme dans le corrigé : pas de « le MJ doit… ».\n"
        "- Chaque situation porte sur UNE règle précise, écrite dans les extraits. N'utilise "
        "aucune règle absente des extraits et n'importe pas les habitudes d'un autre jeu. Si les "
        'extraits ne contiennent aucune règle applicable à la table, renvoie {"drills": []}.\n'
        '- "excerpt" : le passage des extraits qui tranche la situation, COPIÉ MOT POUR MOT '
        "(1 à 4 phrases qui se suivent). Ne reformule pas, ne corrige pas, ne coupe pas au milieu, "
        "n'ajoute ni points de suspension ni guillemets.\n"
        '- "section" : le titre EXACT de la section d\'où vient ce passage.\n'
        '- "ruling" : ce que le MJ doit faire à la table, en 2 à 4 phrases, en s\'appuyant '
        "uniquement sur le passage cité.\n"
        "- Ne lance AUCUN dé et ne calcule aucun résultat : dis quel jet, quelle valeur ou quelle "
        "procédure s'applique, pas ce qui en sort.\n"
        "- Varie les règles et les sections d'une situation à l'autre, et commence par les règles "
        "qui servent le plus souvent en jeu.\n"
        f"- Rédige situations et corrigés en {language_name(language)}. Le passage cité reste "
        "dans la langue des extraits, tel quel.\n"
        "Renvoie maintenant le JSON."
    )


def rule_drill_review_prompt(system_name: str, section_title: str, section_text: str,
                             situation: str, excerpt: str, ruling: str, answer: str,
                             language: str) -> str:
    """Prompt de comparaison : la décision écrite par le MJ face au corrigé."""
    return (
        f"Un MJ s'entraîne aux règles du jeu de rôle « {_system_label(system_name)} ». "
        "Il a tranché une situation de mémoire ; compare sa décision aux règles.\n\n"
        f"Règles — section « {section_title.strip()} » (SEULE source autorisée) :\n"
        f"{section_text.strip()}\n\n"
        f"Situation :\n{situation.strip()}\n\n"
        f"Passage qui s'applique :\n{excerpt.strip()}\n\n"
        f"Corrigé de référence :\n{ruling.strip()}\n\n"
        f"Décision du MJ :\n{answer.strip()}\n\n"
        "Règles IMPÉRATIVES :\n"
        "- Réponds UNIQUEMENT par un objet JSON valide, sans texte autour.\n"
        '- Format exact : {"verdict": "right", "feedback": "…"}\n'
        '- "verdict" : "right" si la décision applique la règle ; "partial" si elle va dans le '
        'bon sens mais oublie ou déforme un point ; "off" si elle applique autre chose.\n'
        '- "feedback" : 1 à 3 phrases adressées au MJ à la deuxième personne (« vous » en '
        "français). Dis ce qui est juste, puis ce qui manque "
        "ou diverge, en nommant le point de règle. Une décision différente du corrigé mais "
        "conforme aux règles fournies est juste.\n"
        "- Juge sur le fond, pas sur la formulation ni sur l'orthographe.\n"
        "- Ne t'appuie que sur les règles fournies. Ne lance aucun dé et ne calcule rien.\n"
        f"- Rédige le retour en {language_name(language)}.\n"
        "Renvoie maintenant le JSON."
    )
