package com.loremind.domain.gamesystemcontext;

import com.loremind.domain.shared.template.FieldType;

import java.util.List;

/**
 * Champ proposé pour un modèle de fiche, tiré des règles du système.
 * <p>
 * C'est une PROPOSITION : rien n'est enregistré. Le MJ choisit les champs à ajouter
 * à son modèle, puis enregistre le système comme d'habitude.
 *
 * @param name   nom du champ, dans les termes des règles
 * @param type   {@code TEXT}, {@code NUMBER} ou {@code KEY_VALUE_LIST}
 * @param labels lignes d'une liste de valeurs (vide pour les autres types)
 * @param source titre de la section de règles d'où vient le champ, ou chaîne vide
 */
public record SheetFieldProposal(String name, FieldType type, List<String> labels, String source) {
}
