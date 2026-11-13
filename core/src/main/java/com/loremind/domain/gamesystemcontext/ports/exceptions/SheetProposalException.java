package com.loremind.domain.gamesystemcontext.ports.exceptions;

/**
 * Erreur de domaine : la proposition d'un modèle de fiche a échoué (Brain
 * injoignable, fournisseur IA en erreur, réponse inexploitable). Les couches
 * supérieures la traduisent en réponse HTTP sans connaître l'adapter concret.
 */
public class SheetProposalException extends RuntimeException {

    public SheetProposalException(String message) {
        super(message);
    }

    public SheetProposalException(String message, Throwable cause) {
        super(message, cause);
    }
}
