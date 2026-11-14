"""Prompt du relevé de sorts dans un texte de règles.

Le MJ a déjà les règles de son système ; il veut en tirer un catalogue de sorts sans les
retaper. Le Core envoie UN morceau de règles (borné) et les champs du modèle de sort ; ce
module ne fait que formuler le prompt.

Un principe tient toute la fonction : le modèle DÉSIGNE, il n'écrit pas. Il rend le nom du
sort tel qu'il est dans le texte, son niveau, son école, et les premiers mots de son bloc ;
la description, elle, est reprise du texte par le code (cf. spell_location), mot pour mot.
"""


def _system_label(system_name: str) -> str:
    return system_name.strip() if system_name and system_name.strip() else "ce jeu"


def spell_extraction_prompt(system_name: str, section_title: str, text: str,
                            fields: list[dict], avoid: list[str]) -> str:
    """Prompt du relevé. `fields` = [{"name", "type"}] (peut être vide) ; `avoid` = noms déjà relevés."""
    field_lines = []
    for field in fields or []:
        name = str(field.get("name") or "").strip()
        if not name:
            continue
        kind = "nombre" if str(field.get("type") or "").upper() == "NUMBER" else "texte"
        field_lines.append(f"- {name} ({kind})")
    if field_lines:
        fields_block = (
            "Champs d'un sort dans ce système (les SEULES clés autorisées dans \"values\") :\n"
            + "\n".join(field_lines) + "\n"
            'Dans "values", ne mets un champ que si le texte donne sa valeur pour ce sort ; '
            "recopie la valeur telle qu'elle est écrite. Un champ « nombre » ne reçoit que des "
            "chiffres.\n"
        )
    else:
        fields_block = 'Aucun champ particulier n\'est défini : renvoie "values": {}.\n'
    avoided = "\n".join(f"- {name.strip()}" for name in avoid or [] if name and name.strip())
    avoid_block = (
        "\nSorts DÉJÀ relevés (ne les renvoie pas) :\n"
        f"{avoided}\n" if avoided else ""
    )
    title = section_title.strip()
    source = f"section « {title} »" if title else "extrait"
    return (
        f"Tu aides un MJ à constituer le catalogue de sorts du jeu de rôle "
        f"« {_system_label(system_name)} » à partir de ses règles.\n"
        "Relève CHAQUE sort décrit dans le texte ci-dessous. Compte comme un sort tout effet "
        "magique NOMMÉ que l'on lance ou active et dont le texte décrit l'effet (sort, "
        "incantation, prière, pouvoir, rituel…).\n\n"
        f"Texte des règles — {source} (SEULE source autorisée) :\n"
        f"{text.strip()}\n\n"
        f"{fields_block}"
        f"{avoid_block}\n"
        "Règles IMPÉRATIVES :\n"
        "- Réponds UNIQUEMENT par un objet JSON valide, sans texte autour.\n"
        '- Format exact : {"spells": [{"name": "…", "level": "…", "school": "…", '
        '"values": {"Champ": "valeur"}, "start": "…"}]}\n'
        '- "name" : le nom du sort, écrit EXACTEMENT comme dans le texte.\n'
        '- "level" : son niveau si le texte le donne, sinon "". Écris-le TOUJOURS de la même '
        "façon : un niveau numéroté par son SEUL nombre (« 1 », jamais « Niveau 1 » ni "
        "« NIVEAU 1 ») ; un sort de niveau 0 (tour de magie, cantrip, sort mineur) par "
        "« Tour de magie » si le texte est en français, « Cantrip » s'il est en anglais ; un "
        "autre palier par le terme du texte (« Rang II »). N'y ajoute rien d'autre (ni zone, ni "
        "type, ni durée).\n"
        '- "school" : son école, sa liste ou sa tradition si le texte la donne, sinon "". Donne '
        "son nom COURT, au singulier, sans « Sorts de » ni « École de » (« Foudre », pas « Sorts "
        "de foudre »), écrit de la même façon pour tous les sorts de cette école. Si le titre de "
        "la section ou un titre placé au-dessus du sort nomme l'école, c'est elle.\n"
        '- "start" : les 4 à 8 PREMIERS MOTS du bloc de ce sort, COPIÉS MOT POUR MOT depuis le '
        "texte, à partir de la ligne qui ouvre le sort (la ligne de son niveau si elle est juste "
        "au-dessus de son nom, sinon la ligne de son nom).\n"
        "- Ne recopie PAS la description du sort : l'application la reprend elle-même dans le "
        "texte, mot pour mot. Ne résume rien, ne traduis rien.\n"
        "- N'invente aucun sort et ne complète pas avec ce que tu sais d'un autre jeu. Un sort "
        "seulement cité, sans que le texte décrive son effet, n'est pas relevé.\n"
        "- Ne relève pas les règles générales de magie (comment lancer un sort, ce que coûte la "
        "magie) : seulement les sorts eux-mêmes.\n"
        "- Un OBJET n'est pas un sort, même s'il permet d'en lancer un : ne relève ni parchemin, "
        "ni baguette, ni potion, ni flacon, ni anneau, ni aucun autre objet magique.\n"
        '- Si le texte ne décrit aucun sort, renvoie {"spells": []}.\n'
        "- Garde la langue du texte : ne traduis pas les noms.\n"
        "Renvoie maintenant le JSON."
    )
