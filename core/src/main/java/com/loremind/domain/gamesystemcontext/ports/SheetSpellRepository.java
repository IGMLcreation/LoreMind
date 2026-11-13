package com.loremind.domain.gamesystemcontext.ports;

import com.loremind.domain.gamesystemcontext.SheetKind;

import java.util.List;

/**
 * Port de sortie : sorts connus d'une fiche (PJ, PNJ ou ennemi), comme liens vers des sorts
 * du catalogue du système.
 */
public interface SheetSpellRepository {

    /** Identifiants des sorts connus de la fiche, dans l'ordre choisi. */
    List<String> findSpellIds(SheetKind kind, String ownerId);

    /** Remplace les sorts connus de la fiche par cette liste, dans cet ordre. */
    void replace(SheetKind kind, String ownerId, List<String> spellIds);
}
