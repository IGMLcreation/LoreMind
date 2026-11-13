package com.loremind.application.gamesystemcontext;

import com.loremind.application.gamesystemcontext.SpellCatalogService.Catalog;
import com.loremind.application.gamesystemcontext.SpellCatalogService.SpellData;
import com.loremind.domain.gamesystemcontext.GameSystem;
import com.loremind.domain.gamesystemcontext.Spell;
import com.loremind.domain.gamesystemcontext.ports.GameSystemRepository;
import com.loremind.domain.gamesystemcontext.ports.SpellRepository;
import com.loremind.domain.shared.template.FieldType;
import com.loremind.domain.shared.template.TemplateField;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpellCatalogServiceTest {

    /** Dépôt en mémoire : assez pour suivre les créations, mises à jour et suppressions. */
    private static final class InMemorySpells implements SpellRepository {
        private final Map<String, Spell> byId = new LinkedHashMap<>();
        private int nextId = 100;

        @Override
        public Spell save(Spell spell) {
            if (spell.getId() == null) spell.setId(String.valueOf(nextId++));
            byId.put(spell.getId(), spell);
            return spell;
        }

        @Override
        public List<Spell> findByGameSystemId(String gameSystemId) {
            return byId.values().stream()
                    .filter(s -> gameSystemId.equals(s.getGameSystemId()))
                    .sorted(Comparator.comparingInt(Spell::getOrder))
                    .toList();
        }

        @Override
        public void deleteById(String id) {
            byId.remove(id);
        }

        @Override
        public List<String> existingIds(List<String> ids) {
            return ids.stream().filter(byId::containsKey).toList();
        }
    }

    private final GameSystemRepository systems = mock(GameSystemRepository.class);
    private final InMemorySpells spells = new InMemorySpells();
    private final SpellCatalogService service = new SpellCatalogService(systems, spells);
    private final GameSystem system = GameSystem.builder().id("g1").name("Brumes").build();

    @BeforeEach
    void systemExists() {
        when(systems.findById("g1")).thenReturn(Optional.of(system));
        when(systems.findById("inconnu")).thenReturn(Optional.empty());
        when(systems.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private static SpellData spell(String id, String name) {
        return new SpellData(id, name, null, null, null, null);
    }

    private static TemplateField field(String name, FieldType type) {
        return TemplateField.builder().name(name).type(type).build();
    }

    private Spell stored(String id, String gameSystemId, String name, int order) {
        Spell spell = Spell.builder().id(id).gameSystemId(gameSystemId).name(name).order(order).build();
        spells.byId.put(id, spell);
        return spell;
    }

    @Test
    void get_renvoieLeModeleEtLesSortsDansLOrdre() {
        system.replaceSpellTemplate(List.of(field("Portée", FieldType.TEXT)));
        stored("2", "g1", "Bouclier", 1);
        stored("1", "g1", "Éclair", 0);
        stored("9", "g2", "D'un autre système", 0);

        Catalog catalog = service.get("g1");

        assertThat(catalog.template()).extracting(TemplateField::getName).containsExactly("Portée");
        assertThat(catalog.spells()).extracting(Spell::getName).containsExactly("Éclair", "Bouclier");
    }

    @Test
    void get_unSystemeSansModeleADesListesVides() {
        Catalog catalog = service.get("g1");

        assertThat(catalog.template()).isEmpty();
        assertThat(catalog.spells()).isEmpty();
    }

    @Test
    void replace_creeMetAJourEtSupprime_enGardantLesIdentifiants() {
        stored("1", "g1", "Éclair", 0);
        stored("2", "g1", "Bouclier", 1);
        stored("3", "g1", "À retirer", 2);

        Map<String, String> values = new HashMap<>();
        values.put(" Portée ", " 12 m ");
        values.put("Durée", "  ");
        values.put("Ancien champ", "gardé");
        Catalog catalog = service.replace("g1",
                List.of(field("Portée", FieldType.TEXT), field("Coût", FieldType.NUMBER)),
                List.of(new SpellData("2", "  Bouclier de brume ", " 2 ", " Abjuration ", "  Pare un coup.  ", values),
                        spell(null, "Nouveau sort"),
                        spell("1", "Éclair")));

        assertThat(catalog.spells()).extracting(Spell::getId, Spell::getName, Spell::getOrder).containsExactly(
                tuple("2", "Bouclier de brume", 0), tuple("100", "Nouveau sort", 1), tuple("1", "Éclair", 2));
        Spell shield = catalog.spells().get(0);
        assertThat(shield.getLevel()).isEqualTo("2");
        assertThat(shield.getSchool()).isEqualTo("Abjuration");
        assertThat(shield.getDescription()).isEqualTo("Pare un coup.");
        // Valeur vide retirée ; valeur d'un champ sorti du modèle gardée.
        assertThat(shield.getValues()).containsOnly(Map.entry("Portée", "12 m"), Map.entry("Ancien champ", "gardé"));
        assertThat(catalog.spells().get(1).getGameSystemId()).isEqualTo("g1");
        assertThat(spells.byId).doesNotContainKey("3");
        assertThat(system.getSpellTemplate()).extracting(TemplateField::getName).containsExactly("Portée", "Coût");
        verify(systems).save(system);
    }

    @Test
    void replace_unIdentifiantInconnuDUnAutreSystemeOuRepete_donneUnNouveauSort() {
        stored("1", "g1", "Éclair", 0);
        stored("9", "g2", "D'un autre système", 0);

        Catalog catalog = service.replace("g1", null,
                List.of(spell("1", "Éclair"), spell("1", "Copie"), spell("9", "Volé"), spell("777", "Inconnu")));

        assertThat(catalog.spells()).extracting(Spell::getId).containsExactly("1", "100", "101", "102");
        assertThat(spells.byId.get("9").getName()).isEqualTo("D'un autre système");
        assertThat(spells.byId.get("9").getGameSystemId()).isEqualTo("g2");
    }

    @Test
    void replace_listeVide_videLeCatalogueDuSystemeSeulement() {
        stored("1", "g1", "Éclair", 0);
        stored("9", "g2", "D'un autre système", 0);

        assertThat(service.replace("g1", List.of(), null).spells()).isEmpty();
        assertThat(spells.byId).containsOnlyKeys("9");
    }

    @Test
    void replace_refuseUnSortSansNom_sansRienModifier() {
        stored("1", "g1", "Éclair", 0);
        List<SpellData> incoming = new ArrayList<>();
        incoming.add(spell(null, "Bouclier"));
        incoming.add(spell(null, "   "));

        assertThatThrownBy(() -> service.replace("g1", List.of(field("Portée", FieldType.TEXT)), incoming))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pas de nom");
        assertThat(spells.byId).containsOnlyKeys("1");
        assertThat(system.getSpellTemplate()).isEmpty();
        verify(systems, never()).save(any());
    }

    @Test
    void replace_refuseUnModeleAvecUnChampNonSimpleEnDoubleOuSansNom() {
        assertThatThrownBy(() -> service.replace("g1", List.of(field("Blason", FieldType.IMAGE)), List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Blason");
        assertThatThrownBy(() -> service.replace("g1",
                List.of(field("Portée", FieldType.TEXT), field("portée", FieldType.TEXT)), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.replace("g1", List.of(field(" ", FieldType.TEXT)), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        verify(systems, never()).save(any());
    }

    @Test
    void replace_coupeUnLibelleTropLong_etRefuseUnCatalogueDemesure() {
        Catalog catalog = service.replace("g1", null, List.of(spell(null, "x".repeat(300))));
        assertThat(catalog.spells().get(0).getName()).hasSize(SpellCatalogService.MAX_LABEL_CHARS);

        List<SpellData> tooMany = new ArrayList<>();
        for (int i = 0; i <= SpellCatalogService.MAX_SPELLS; i++) tooMany.add(spell(null, "Sort " + i));
        assertThatThrownBy(() -> service.replace("g1", null, tooMany)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void systemeInconnu_estRefuse() {
        assertThatThrownBy(() -> service.get("inconnu")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.replace("inconnu", List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
