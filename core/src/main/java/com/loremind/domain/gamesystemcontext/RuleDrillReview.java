package com.loremind.domain.gamesystemcontext;

import java.util.Locale;
import java.util.Optional;

/** Comparaison de la décision écrite par le MJ avec les règles : un verdict et un retour court. */
public record RuleDrillReview(Verdict verdict, String feedback) {

    public enum Verdict {
        /** La décision applique la règle. */
        RIGHT,
        /** Elle va dans le bon sens mais oublie ou déforme un point. */
        PARTIAL,
        /** Elle applique autre chose. */
        OFF;

        /** Nom échangé avec le front et le Brain ({@code right}, {@code partial}, {@code off}). */
        public String wireName() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Optional<Verdict> fromWireName(String value) {
            if (value == null) return Optional.empty();
            String wanted = value.trim().toLowerCase(Locale.ROOT);
            for (Verdict verdict : values()) {
                if (verdict.wireName().equals(wanted)) return Optional.of(verdict);
            }
            return Optional.empty();
        }
    }
}
