package com.loremind.domain.gamesystemcontext.ports;

import com.loremind.domain.gamesystemcontext.RuleDrillReview;

import java.util.List;
import java.util.Map;

/**
 * Port de sortie : l'IA qui prépare l'entraînement aux règles.
 * <p>
 * Les réponses sont des candidats bruts : la vérification des extraits contre les règles
 * est faite par le service appelant, jamais par l'adapter.
 *
 * @throws com.loremind.domain.gamesystemcontext.ports.exceptions.RuleTrainingException
 *         si l'IA est injoignable ou répond de façon inexploitable
 */
public interface RuleTrainingCoach {

    /** Une scène du scénario, résumée : le décor d'une situation. */
    record SceneBrief(String name, String kind, String text) {}

    /** Situation proposée. {@code scene} : rang de la scène dans la liste envoyée (à partir de 1), 0 si aucune. */
    record DrillCandidate(int scene, String situation, String section, String excerpt, String ruling) {}

    /** Prépare {@code count} situations, corrigé compris, à partir des sections de règles fournies. */
    List<DrillCandidate> prepare(String systemName, Map<String, String> sections,
                                 List<SceneBrief> scenes, int count, List<String> avoid);

    /** Compare la décision du MJ aux règles de la section et au corrigé de la situation. */
    RuleDrillReview review(String systemName, String sectionTitle, String sectionText,
                           String situation, String excerpt, String ruling, String answer);
}
