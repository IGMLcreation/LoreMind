package com.loremind.domain.gamesystemcontext.ports;

import java.util.List;
import java.util.Map;

/**
 * Port de sortie : relève les sorts décrits dans un morceau de règles (IA).
 * <p>
 * Le relevé n'est qu'une proposition : l'appelant vérifie chaque sort contre le texte
 * envoyé avant de le montrer.
 */
public interface SpellProposer {

    /** Un champ du modèle de sort du système. {@code number} : le champ attend un nombre. */
    record SpellField(String name, boolean number) {}

    /**
     * Un sort relevé, non vérifié. {@code excerpt} : passage du texte censé venir mot pour
     * mot de la description du sort.
     */
    record SpellCandidate(String name, String level, String school, String description,
                          Map<String, String> values, String excerpt) {}

    /**
     * @param avoid noms de sorts déjà connus, à ne pas relever de nouveau
     * @throws com.loremind.domain.gamesystemcontext.ports.exceptions.SpellProposalException
     *         si l'IA est indisponible ou si sa réponse est inexploitable
     */
    List<SpellCandidate> extract(String systemName, String sectionTitle, String text,
                                 List<SpellField> fields, List<String> avoid);
}
