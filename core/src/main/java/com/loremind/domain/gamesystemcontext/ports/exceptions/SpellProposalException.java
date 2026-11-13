package com.loremind.domain.gamesystemcontext.ports.exceptions;

/**
 * Erreur de domaine : le relevé des sorts dans les règles n'a pas pu se faire (Brain
 * injoignable, fournisseur IA en erreur, réponse inexploitable). Les couches supérieures
 * la traduisent en réponse HTTP sans connaître l'adapter concret.
 */
public class SpellProposalException extends RuntimeException {

    public SpellProposalException(String message) {
        super(message);
    }

    public SpellProposalException(String message, Throwable cause) {
        super(message, cause);
    }
}
