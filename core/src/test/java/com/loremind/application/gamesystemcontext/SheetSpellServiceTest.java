package com.loremind.application.gamesystemcontext;

import com.loremind.domain.campaigncontext.bestiary.Character;
import com.loremind.domain.campaigncontext.bestiary.Enemy;
import com.loremind.domain.campaigncontext.bestiary.Npc;
import com.loremind.domain.campaigncontext.ports.CharacterRepository;
import com.loremind.domain.campaigncontext.ports.EnemyRepository;
import com.loremind.domain.campaigncontext.ports.NpcRepository;
import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.SheetSpellRepository;
import com.loremind.domain.gamesystemcontext.ports.SpellRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SheetSpellServiceTest {

    private final SheetSpellRepository links = mock(SheetSpellRepository.class);
    private final SpellRepository spells = mock(SpellRepository.class);
    private final CharacterRepository characters = mock(CharacterRepository.class);
    private final NpcRepository npcs = mock(NpcRepository.class);
    private final EnemyRepository enemies = mock(EnemyRepository.class);
    private final SheetSpellService service = new SheetSpellService(links, spells, characters, npcs, enemies);

    @BeforeEach
    void sheets() {
        when(characters.findById("1")).thenReturn(Optional.of(Character.builder().id("1").build()));
        when(npcs.findById("2")).thenReturn(Optional.of(Npc.builder().id("2").build()));
        when(enemies.findById("3")).thenReturn(Optional.of(Enemy.builder().id("3").build()));
        when(characters.findById("9")).thenReturn(Optional.empty());
    }

    @Test
    void spellIds_renvoieLesSortsConnusDeLaFiche() {
        when(links.findSpellIds(SheetKind.NPC, "2")).thenReturn(List.of("12", "10"));

        assertThat(service.spellIds(SheetKind.NPC, "2")).containsExactly("12", "10");
    }

    @Test
    void replace_gardeLOrdre_etIgnoreLesDoublonsLesSortsDisparusEtLesIdentifiantsMalFormes() {
        when(spells.existingIds(List.of("12", "10", "77"))).thenReturn(List.of("10", "12"));

        List<String> kept = service.replace(SheetKind.ENEMY, "3", Arrays.asList(" 12 ", "10", "12", "77", "abc", null, " "));

        assertThat(kept).containsExactly("12", "10");
        verify(links).replace(SheetKind.ENEMY, "3", List.of("12", "10"));
    }

    @Test
    void replace_listeVideOuAbsente_videLesSortsConnus() {
        when(spells.existingIds(List.of())).thenReturn(List.of());

        assertThat(service.replace(SheetKind.CHARACTER, "1", null)).isEmpty();
        verify(links).replace(SheetKind.CHARACTER, "1", List.of());
    }

    @Test
    void uneFicheInconnueOuUnIdentifiantMalForme_estRefuse() {
        assertThatThrownBy(() -> service.spellIds(SheetKind.CHARACTER, "9"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("character 9");
        assertThatThrownBy(() -> service.replace(SheetKind.CHARACTER, "abc", List.of("1")))
                .isInstanceOf(IllegalArgumentException.class);
        // Un PNJ n'est pas un PJ : l'identifiant 2 n'existe que chez les PNJ.
        assertThatThrownBy(() -> service.replace(SheetKind.ENEMY, "2", List.of("1")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(links, never()).replace(any(), any(), any());
    }

    @Test
    void replace_refuseUneListeDemesuree() {
        List<String> tooMany = new ArrayList<>();
        for (int i = 1; i <= SheetSpellService.MAX_SPELLS + 1; i++) tooMany.add(String.valueOf(i));

        assertThatThrownBy(() -> service.replace(SheetKind.CHARACTER, "1", tooMany))
                .isInstanceOf(IllegalArgumentException.class);
        verify(links, never()).replace(any(), any(), any());
    }
}
