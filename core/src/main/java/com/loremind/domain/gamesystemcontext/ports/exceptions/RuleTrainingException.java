package com.loremind.domain.gamesystemcontext.ports.exceptions;

/**
 * Erreur de domaine : l'entraînement aux règles n'a pas pu être préparé ou corrigé (Brain
 * injoignable, fournisseur IA en erreur, réponse inexploitable). Les couches supérieures
 * la traduisent en réponse HTTP sans connaître l'adapter concret.
 */
public class RuleTrainingException extends RuntimeException {

    public RuleTrainingException(String message) {
        super(message);
    }

    public RuleTrainingException(String message, Throwable cause) {
        super(message, cause);
    }
}
