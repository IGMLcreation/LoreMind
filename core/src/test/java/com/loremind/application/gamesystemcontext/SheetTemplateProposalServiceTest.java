package com.loremind.application.gamesystemcontext;

import com.loremind.application.gamesystemcontext.SheetTemplateProposalService.RuleSection;
import com.loremind.domain.gamesystemcontext.SheetFieldProposal;
import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.SheetTemplateAdvisor;
import com.loremind.domain.gamesystemcontext.ports.SheetTemplateAdvisor.Candidate;
import com.loremind.domain.shared.template.FieldType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Proposition d'un modèle de fiche : quelles règles partent vers l'IA, et ce qui est
 * gardé de sa réponse.
 */
class SheetTemplateProposalServiceTest {

    private final SheetTemplateAdvisor advisor = mock(SheetTemplateAdvisor.class);
    private final SheetTemplateProposalService service = new SheetTemplateProposalService(advisor);

    private static Map<String, String> sections(String... titlesAndContents) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < titlesAndContents.length; i += 2) {
            out.put(titlesAndContents[i], titlesAndContents[i + 1]);
        }
        return out;
    }

    // --- propose ---------------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    void propose_envoieLesSectionsUtilesEtRenvoieLesChampsTries() {
        when(advisor.propose(any(), any(), any(), any())).thenReturn(List.of(
                new Candidate("Caractéristiques", "KEY_VALUE_LIST", List.of("Force", "Agilité"), "combat"),
                new Candidate("Nom", "TEXT", List.of(), "")));

        List<SheetFieldProposal> fields = service.propose(SheetKind.CHARACTER, "  Nimble ", List.of(
                new RuleSection("Conseils au Maître de Jeu", "Soyez juste."),
                new RuleSection("Combat", "Les PV…"),
                new RuleSection("Création de personnage", "Six caractéristiques.")),
                Arrays.asList(" Histoire ", " ", null));

        ArgumentCaptor<Map<String, String>> sent = ArgumentCaptor.forClass(Map.class);
        verify(advisor).propose(eq(SheetKind.CHARACTER), eq("Nimble"), sent.capture(), eq(List.of("Histoire")));
        assertThat(sent.getValue().keySet()).containsExactly("Création de personnage", "Combat");
        assertThat(fields).containsExactly(new SheetFieldProposal(
                "Caractéristiques", FieldType.KEY_VALUE_LIST, List.of("Force", "Agilité"), "Combat"));
    }

    @Test
    void propose_sansRegle_estRefuseSansAppelerLIA() {
        List<RuleSection> empty = List.of(new RuleSection("Combat", "   "), new RuleSection(" ", "texte"));

        assertThatThrownBy(() -> service.propose(SheetKind.ENEMY, "X", empty, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.propose(SheetKind.ENEMY, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(advisor);
    }

    // --- Choix des sections ----------------------------------------------------------------

    @Test
    void mergeSections_reunitLesTitresIdentiquesEtIgnoreLesVides() {
        Map<String, String> merged = SheetTemplateProposalService.mergeSections(Arrays.asList(
                new RuleSection("Combat", " Initiative. "),
                null,
                new RuleSection("Magie", ""),
                new RuleSection("combat", "Dégâts.")));

        assertThat(merged).containsExactly(Map.entry("Combat", "Initiative.\n\nDégâts."));
    }

    @Test
    void selectSections_suitLaPrioriteDeLaFichePuisLOrdreDuDocument() {
        Map<String, String> all = sections(
                "Combat", "c", "Monstres", "m", "Compétences", "s", "Caractéristiques et tests", "a", "Lore", "l");

        assertThat(SheetTemplateProposalService.selectSections(all, SheetKind.CHARACTER).keySet())
                .containsExactly("Caractéristiques et tests", "Compétences", "Combat");
        assertThat(SheetTemplateProposalService.selectSections(all, SheetKind.ENEMY).keySet())
                .containsExactly("Monstres", "Combat", "Caractéristiques et tests");
        assertThat(SheetTemplateProposalService.selectSections(all, SheetKind.NPC).keySet())
                .containsExactly("Caractéristiques et tests", "Combat", "Compétences");
    }

    @Test
    void selectSections_sansTitreReconnu_prendToutDansLOrdre() {
        Map<String, String> all = sections("Chapitre 1", "a", "Chapitre 2", "b");

        assertThat(SheetTemplateProposalService.selectSections(all, SheetKind.CHARACTER).keySet())
                .containsExactly("Chapitre 1", "Chapitre 2");
    }

    @Test
    void selectSections_borneChaqueSectionEtLeTotal() {
        String line = "x".repeat(99) + "\n";
        Map<String, String> all = new LinkedHashMap<>();
        for (int i = 1; i <= 4; i++) {
            all.put("Personnage " + i, line.repeat(120)); // 12 000 caractères chacune
        }

        Map<String, String> selected = SheetTemplateProposalService.selectSections(all, SheetKind.CHARACTER);

        assertThat(selected.keySet()).containsExactly("Personnage 1", "Personnage 2", "Personnage 3");
        assertThat(selected.get("Personnage 1")).endsWith("\n[…]")
                .hasSizeLessThanOrEqualTo(SheetTemplateProposalService.MAX_SECTION_CHARS + 4);
        int total = selected.values().stream().mapToInt(String::length).sum();
        assertThat(total).isLessThanOrEqualTo(SheetTemplateProposalService.MAX_RULES_CHARS + 12);
    }

    @Test
    void selectSections_unResteDeBudgetTropPetitNEstPasUtilise() {
        Map<String, String> all = sections(
                "Personnage A", "a".repeat(8_000), "Personnage B", "b".repeat(8_000),
                "Personnage C", "c".repeat(7_900), "Personnage D", "d".repeat(5_000));

        assertThat(SheetTemplateProposalService.selectSections(all, SheetKind.CHARACTER).keySet())
                .containsExactly("Personnage A", "Personnage B", "Personnage C");
    }

    // --- Tri de la réponse -----------------------------------------------------------------

    @Test
    void validate_ecarteLesChampsInutilisables() {
        List<Candidate> candidates = new ArrayList<>(List.of(
                new Candidate("  Points   de vie ", "number", null, "Combat"),
                new Candidate("points de vie", "NUMBER", List.of(), ""),          // doublon
                new Candidate("Inventaire", "TABLE", List.of("Objet"), ""),       // type non proposable
                new Candidate("Portrait", "IMAGE", List.of(), ""),
                new Candidate("Mystère", "RUNE", List.of(), ""),                  // type inconnu
                new Candidate("Sans type", null, List.of(), ""),
                new Candidate("Name", "TEXT", List.of(), ""),                     // géré par l'appli
                new Candidate("x".repeat(61), "TEXT", List.of(), ""),             // une phrase, pas un nom
                new Candidate("Sauvegardes", "KEY_VALUE_LIST", List.of("Vigueur"), ""),  // une seule ligne
                new Candidate("Classe", "TEXT", List.of("ignorée"), "Section jamais envoyée")));
        candidates.add(null);
        candidates.add(new Candidate(" ", "TEXT", List.of(), ""));

        List<SheetFieldProposal> fields = SheetTemplateProposalService.validate(
                candidates, SheetKind.CHARACTER, Set.of("Combat"));

        assertThat(fields).containsExactly(
                new SheetFieldProposal("Points de vie", FieldType.NUMBER, List.of(), "Combat"),
                new SheetFieldProposal("Classe", FieldType.TEXT, List.of(), ""));
    }

    @Test
    void validate_nettoieLesLignesDUneListe() {
        List<String> labels = new ArrayList<>(Arrays.asList(" Force ", "force", "", null, "y".repeat(41), "Agilité"));
        for (int i = 0; i < 40; i++) labels.add("Ligne " + i);

        List<SheetFieldProposal> fields = SheetTemplateProposalService.validate(
                List.of(new Candidate("Caractéristiques", "KEY_VALUE_LIST", labels, "")),
                SheetKind.CHARACTER, Set.of());

        assertThat(fields).hasSize(1);
        assertThat(fields.get(0).labels()).hasSize(SheetTemplateProposalService.MAX_LABELS)
                .startsWith("Force", "Agilité", "Ligne 0");
    }

    @Test
    void validate_leNiveauEstReserveSurLaFicheDEnnemiSeulement() {
        List<Candidate> level = List.of(new Candidate("Niveau", "NUMBER", List.of(), ""));

        assertThat(SheetTemplateProposalService.validate(level, SheetKind.ENEMY, Set.of())).isEmpty();
        assertThat(SheetTemplateProposalService.validate(level, SheetKind.CHARACTER, Set.of())).hasSize(1);
    }

    @Test
    void validate_plafonneLeNombreDeChamps() {
        List<Candidate> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) many.add(new Candidate("Champ " + i, "TEXT", List.of(), ""));

        assertThat(SheetTemplateProposalService.validate(many, SheetKind.NPC, Set.of()))
                .hasSize(SheetTemplateProposalService.MAX_FIELDS);
        assertThat(SheetTemplateProposalService.validate(null, SheetKind.NPC, Set.of())).isEmpty();
    }

    // --- SheetKind -------------------------------------------------------------------------

    @Test
    void sheetKind_seLitDepuisSonNomDEchange() {
        assertThat(SheetKind.fromWireName(" Enemy ")).contains(SheetKind.ENEMY);
        assertThat(SheetKind.fromWireName("character")).contains(SheetKind.CHARACTER);
        assertThat(SheetKind.fromWireName("npc")).contains(SheetKind.NPC);
        assertThat(SheetKind.fromWireName("dragon")).isEmpty();
        assertThat(SheetKind.fromWireName(null)).isEmpty();
    }
}
