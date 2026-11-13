package com.loremind.domain.gamesystemcontext;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Fiche dont on propose le modèle à partir des règles : PJ, PNJ ou ennemi.
 * <p>
 * Chaque fiche porte ses alias de sections de règles, par ordre de priorité : les
 * sections du premier groupe sont envoyées à l'IA d'abord, puis celles des suivants
 * tant que le budget de taille le permet. Comparaison par {@code contains} sur le
 * titre en minuscules, comme {@link GenerationIntent}.
 */
public enum SheetKind {

    CHARACTER("character", List.of(
            Set.of("personnage", "character", "caractéristique", "caracteristique",
                    "attribut", "attribute", "abilit", "stats"),
            Set.of("compétence", "competence", "skill", "classe", "class",
                    "progression", "niveau", "level"),
            Set.of("combat", "équipement", "equipement", "equipment", "magie", "magic", "sort", "spell"))),

    NPC("npc", List.of(
            Set.of("pnj", "npc", "non-joueur", "non joueur", "non-player"),
            Set.of("personnage", "character", "caractéristique", "caracteristique",
                    "attribut", "attribute", "abilit", "stats"),
            Set.of("compétence", "competence", "skill", "combat", "maître", "maitre", "game master"))),

    ENEMY("enemy", List.of(
            Set.of("monstre", "monster", "créature", "creature", "ennemi", "enemy", "enemies",
                    "adversaire", "adversar", "bestiaire", "bestiary"),
            Set.of("combat"),
            Set.of("caractéristique", "caracteristique", "attribut", "attribute", "abilit", "stats",
                    "état", "etat", "condition")));

    private final String wireName;
    private final List<Set<String>> sectionAliases;

    SheetKind(String wireName, List<Set<String>> sectionAliases) {
        this.wireName = wireName;
        this.sectionAliases = sectionAliases;
    }

    /** Nom échangé avec le front et le Brain ({@code character}, {@code npc}, {@code enemy}). */
    public String wireName() {
        return wireName;
    }

    /** Alias de titres de sections, du groupe le plus utile au moins utile. */
    public List<Set<String>> sectionAliases() {
        return sectionAliases;
    }

    public static Optional<SheetKind> fromWireName(String value) {
        if (value == null) return Optional.empty();
        String wanted = value.trim().toLowerCase(Locale.ROOT);
        for (SheetKind kind : values()) {
            if (kind.wireName.equals(wanted)) return Optional.of(kind);
        }
        return Optional.empty();
    }
}
