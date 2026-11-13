"""Prompt du relevé de sorts dans un texte de règles.

Le MJ a déjà les règles de son système ; il veut en tirer un catalogue de sorts sans les
retaper. Le Core envoie UN morceau de règles (borné) et les champs du modèle de sort ; ce
module ne fait que formuler le prompt.

Un principe tient toute la fonction : le modèle RELÈVE, il n'écrit pas. Le nom du sort est
celui du texte, la description est recopiée, et chaque sort cite un passage MOT POUR MOT :
le Core vérifie que le nom et le passage se retrouvent dans le texte envoyé, et écarte le
sort sinon.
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
        '"description": "…", "values": {"Champ": "valeur"}, "excerpt": "…"}]}\n'
        '- "name" : le nom du sort, écrit EXACTEMENT comme dans le texte.\n'
        '- "level" : son niveau, rang, cercle ou palier si le texte le donne (« 1 », « Tour de '
        'magie », « Rang II »), sinon "".\n'
        '- "school" : son école, sa liste ou sa tradition si le texte la donne, sinon "".\n'
        '- "description" : ce que fait le sort, RECOPIÉ depuis le texte, en entier. Ne résume '
        "pas, ne traduis pas, n'ajoute rien. Laisse de côté la ligne du nom et les valeurs déjà "
        'rangées dans "level", "school" ou "values".\n'
        '- "excerpt" : UNE phrase de la description de ce sort, COPIÉE MOT POUR MOT depuis le '
        "texte (au moins 25 caractères), sans points de suspension ni guillemets ajoutés.\n"
        "- N'invente aucun sort et ne complète pas avec ce que tu sais d'un autre jeu. Un sort "
        "seulement cité, sans que le texte décrive son effet, n'est pas relevé.\n"
        "- Ne relève pas les règles générales de magie (comment lancer un sort, ce que coûte la "
        "magie) : seulement les sorts eux-mêmes.\n"
        '- Si le texte ne décrit aucun sort, renvoie {"spells": []}.\n'
        "- Garde la langue du texte : ne traduis ni les noms ni les descriptions.\n"
        "Renvoie maintenant le JSON."
    )
