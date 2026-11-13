package com.loremind.application.campaigncontext;

import java.util.regex.Pattern;

/**
 * Identifiants des méthodes guidées et de leurs rôles (« five-room », « room3 »…). Le Core
 * ne connaît pas la liste des méthodes (elles sont décrites côté front) : il vérifie
 * seulement la forme de l'identifiant avant de le stocker.
 */
final class GuidedKeys {

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private GuidedKeys() {
    }

    /**
     * @return l'identifiant nettoyé, ou {@code null} s'il est absent ou vide
     * @throws IllegalArgumentException identifiant mal formé
     */
    static String normalize(String key) {
        if (key == null || key.isBlank()) return null;
        String trimmed = key.trim();
        if (!KEY.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Identifiant de méthode guidée invalide.");
        }
        return trimmed;
    }
}
