package com.loremind.domain.gamesystemcontext.ports;

import com.loremind.domain.gamesystemcontext.Spell;

import java.util.List;

/**
 * Port de sortie pour la persistance du catalogue de sorts d'un système de jeu.
 */
public interface SpellRepository {

    Spell save(Spell spell);

    /** Sorts d'un système, dans l'ordre du catalogue. */
    List<Spell> findByGameSystemId(String gameSystemId);

    void deleteById(String id);

    /** Parmi ces identifiants, ceux qui désignent un sort existant. */
    List<String> existingIds(List<String> ids);
}
