package com.loremind.domain.gamesystemcontext;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * Un sort du catalogue d'un système de jeu.
 * <p>
 * Même principe que les fiches du bestiaire : des champs communs à tous les systèmes
 * (nom, niveau, école, description) + les valeurs des champs propres au système, dont la
 * liste est {@link GameSystem#getSpellTemplate()} (portée, durée, coût…). Les règles de
 * magie, elles, restent dans les sections de règles du système.
 */
@Data
@Builder
public class Spell {

    private String id;

    /** Système de jeu auquel appartient ce sort. */
    private String gameSystemId;

    private String name;

    /** Niveau, rang ou cercle — texte libre (« 3 », « Tour de magie », « Rang II »). Nullable. */
    private String level;

    /** École, liste ou tradition, pour classer (« Évocation », « Druide »). Nullable. */
    private String school;

    /** Ce que fait le sort. Nullable. */
    private String description;

    /** Valeurs des champs du modèle de sort : nom du champ → valeur. Jamais null après construction. */
    private Map<String, String> values;

    /** Rang dans le catalogue. */
    private int order;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Map<String, String> getValues() {
        if (values == null) values = new HashMap<>();
        return values;
    }
}
