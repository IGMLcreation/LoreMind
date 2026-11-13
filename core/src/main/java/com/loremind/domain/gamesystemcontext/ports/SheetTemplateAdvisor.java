package com.loremind.domain.gamesystemcontext.ports;

import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.exceptions.SheetProposalException;

import java.util.List;
import java.util.Map;

/**
 * Port de sortie : propose les champs d'une fiche (PJ, PNJ, ennemi) à partir de
 * sections de règles. L'implémentation délègue à l'IA ; le domaine ne connaît ni
 * HTTP ni le fournisseur.
 */
public interface SheetTemplateAdvisor {

    /** Champ tel que renvoyé par l'IA, avant tri métier (type en texte libre). */
    record Candidate(String name, String type, List<String> labels, String source) {}

    /**
     * @param kind               fiche concernée
     * @param systemName         nom du système de jeu (peut être vide)
     * @param sections           sections de règles utiles, {titre → contenu}, ordre préservé
     * @param existingFieldNames champs déjà présents dans le modèle
     * @return les champs proposés, non triés ; liste vide si les règles ne décrivent pas la fiche
     * @throws SheetProposalException si l'IA est indisponible ou répond de façon inexploitable
     */
    List<Candidate> propose(SheetKind kind, String systemName,
                            Map<String, String> sections, List<String> existingFieldNames);
}
