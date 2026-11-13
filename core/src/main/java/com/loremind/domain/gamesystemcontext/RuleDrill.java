package com.loremind.domain.gamesystemcontext;

/**
 * Une situation d'entraînement aux règles et son corrigé.
 * <p>
 * {@code excerpt} est un passage des règles du système, retrouvé mot pour mot dans la
 * section {@code section} ; {@code ruling} est la lecture qu'en fait l'IA. {@code sceneId}
 * et {@code sceneName} désignent la scène qui sert de décor ({@code null} et vide si la
 * situation n'est rattachée à aucune scène).
 */
public record RuleDrill(String sceneId, String sceneName, String situation,
                        String section, String excerpt, String ruling) {
}
