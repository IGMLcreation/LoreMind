package com.loremind.infrastructure.web.controller;

import java.util.concurrent.TimeUnit;

/**
 * Durée totale maximale d'un import streamé (règles, campagne).
 * <p>
 * Le délai d'un {@code SseEmitter} ne peut pas servir à prévenir le navigateur : quand il
 * expire, l'emitter est déjà marqué terminé et tout envoi lève « ResponseBodyEmitter has
 * already completed » — le flux se coupait sans explication (« Error in input stream » côté
 * navigateur). L'échéance est donc vérifiée par le contrôleur à chaque évènement reçu du
 * Brain (au moins un keep-alive toutes les 15 s), tant que l'emitter peut encore envoyer.
 * Le délai de l'emitter, un peu plus long, ne reste qu'en dernier recours.
 */
final class ImportDeadline {

    /** Marge du délai de l'emitter par rapport à l'échéance vérifiée par le contrôleur. */
    private static final long EMITTER_MARGIN_MS = TimeUnit.MINUTES.toMillis(5);

    private final long startedAt = System.nanoTime();
    private final long maxSeconds;

    ImportDeadline(long maxSeconds) {
        this.maxSeconds = Math.max(0, maxSeconds);
    }

    boolean expired() {
        return System.nanoTime() - startedAt >= TimeUnit.SECONDS.toNanos(maxSeconds);
    }

    /** Délai à donner à l'emitter : l'échéance plus une marge. */
    long emitterTimeoutMs() {
        return TimeUnit.SECONDS.toMillis(maxSeconds) + EMITTER_MARGIN_MS;
    }

    /** Message montré à l'utilisateur quand l'échéance est dépassée. */
    String message() {
        long minutes = Math.max(1, TimeUnit.SECONDS.toMinutes(maxSeconds));
        String duration = minutes >= 120 ? (minutes / 60) + " h" : minutes + " min";
        return "L'import a dépassé la durée maximale autorisée (" + duration + ") et a été interrompu. "
                + "Réessayez avec un modèle plus rapide ou un PDF plus petit.";
    }
}
