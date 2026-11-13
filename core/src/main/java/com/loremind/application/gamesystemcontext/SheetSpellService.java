package com.loremind.application.gamesystemcontext;

import com.loremind.domain.campaigncontext.ports.CharacterRepository;
import com.loremind.domain.campaigncontext.ports.EnemyRepository;
import com.loremind.domain.campaigncontext.ports.NpcRepository;
import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.SheetSpellRepository;
import com.loremind.domain.gamesystemcontext.ports.SpellRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Sorts connus d'une fiche (PJ, PNJ ou ennemi) : des liens vers des sorts du catalogue du
 * système, rangés à part des fiches. Une fiche garde ainsi exactement ce qu'elle portait
 * avant, et un sort retiré du catalogue disparaît de lui-même des fiches.
 */
@Service
public class SheetSpellService {

    /** Garde-fou : aucune fiche ne connaît autant de sorts. */
    static final int MAX_SPELLS = 500;

    private final SheetSpellRepository sheetSpellRepository;
    private final SpellRepository spellRepository;
    private final CharacterRepository characterRepository;
    private final NpcRepository npcRepository;
    private final EnemyRepository enemyRepository;

    public SheetSpellService(SheetSpellRepository sheetSpellRepository, SpellRepository spellRepository,
                             CharacterRepository characterRepository, NpcRepository npcRepository,
                             EnemyRepository enemyRepository) {
        this.sheetSpellRepository = sheetSpellRepository;
        this.spellRepository = spellRepository;
        this.characterRepository = characterRepository;
        this.npcRepository = npcRepository;
        this.enemyRepository = enemyRepository;
    }

    /**
     * @throws IllegalArgumentException si la fiche est inconnue
     */
    public List<String> spellIds(SheetKind kind, String ownerId) {
        requireOwner(kind, ownerId);
        return sheetSpellRepository.findSpellIds(kind, ownerId);
    }

    /**
     * Remplace les sorts connus de la fiche. Les doublons et les sorts qui n'existent plus
     * sont ignorés ; l'ordre reçu est gardé.
     *
     * @throws IllegalArgumentException si la fiche est inconnue ou si la liste est démesurée
     */
    public List<String> replace(SheetKind kind, String ownerId, List<String> spellIds) {
        requireOwner(kind, ownerId);
        List<String> wanted = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String id : spellIds == null ? List.<String>of() : spellIds) {
            if (isNumber(id) && seen.add(id.strip())) wanted.add(id.strip());
        }
        if (wanted.size() > MAX_SPELLS) {
            throw new IllegalArgumentException("Une fiche ne peut pas connaître plus de " + MAX_SPELLS + " sorts.");
        }
        Set<String> existing = new HashSet<>(spellRepository.existingIds(wanted));
        List<String> kept = wanted.stream().filter(existing::contains).toList();
        sheetSpellRepository.replace(kind, ownerId, kept);
        return kept;
    }

    private void requireOwner(SheetKind kind, String ownerId) {
        boolean known = isNumber(ownerId) && switch (kind) {
            case CHARACTER -> characterRepository.findById(ownerId.strip()).isPresent();
            case NPC -> npcRepository.findById(ownerId.strip()).isPresent();
            case ENEMY -> enemyRepository.findById(ownerId.strip()).isPresent();
        };
        if (!known) {
            throw new IllegalArgumentException("Fiche inconnue : " + kind.wireName() + " " + ownerId);
        }
    }

    /** Les identifiants sont des entiers en base : tout le reste est ignoré plutôt que de planter. */
    private static boolean isNumber(String value) {
        return value != null && value.strip().matches("\\d{1,18}");
    }
}
