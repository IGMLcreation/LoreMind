package com.loremind.application.gamesystemcontext;

import com.loremind.application.gamesystemcontext.SpellProposalService.Proposal;
import com.loremind.application.gamesystemcontext.SpellProposalService.ProposedSpell;
import com.loremind.domain.gamesystemcontext.ports.SpellProposer;
import com.loremind.domain.gamesystemcontext.ports.SpellProposer.SpellCandidate;
import com.loremind.domain.gamesystemcontext.ports.SpellProposer.SpellField;
import com.loremind.domain.shared.template.FieldType;
import com.loremind.domain.shared.template.TemplateField;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SpellProposalServiceTest {

    private static final String TEXT = """
            ### **Éclair de givre**
            *Niveau 1 — Évocation.* Portée : 18 m. Coût : 1.
            Un trait de givre frappe une cible : 2d6 dégâts de froid, et sa vitesse est réduite de moitié.

            ### Voile de brume
            Niveau 1 — Illusion. Portée : soi.
            La brume s'enroule autour du lanceur : les attaques à distance contre lui se font avec un dé de moins.
            """;
    private static final String FROST = "Un trait de givre frappe une cible : 2d6 dégâts de froid";
    private static final String VEIL = "La brume s'enroule autour du lanceur";

    private final SpellProposer proposer = mock(SpellProposer.class);
    private final SpellProposalService service = new SpellProposalService(proposer);

    private static TemplateField field(String name, FieldType type) {
        return TemplateField.builder().name(name).type(type).build();
    }

    private static SpellCandidate candidate(String name, String excerpt) {
        return new SpellCandidate(name, "1", "Évocation", "Description de " + name + ".", Map.of(), excerpt);
    }

    @Test
    void propose_envoieLeTexteLesChampsSimplesEtLesNomsConnus_etGardeLesSortsRetrouves() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("portée", " 18 m ");
        values.put("Coût", "1");
        values.put("Hors modèle", "x");
        when(proposer.extract(any(), any(), any(), any(), any())).thenReturn(List.of(
                new SpellCandidate(" éclair de givre ", " 1 ", "Évocation", "  Un trait de givre.  ", values, FROST),
                candidate("Voile de brume", VEIL)));

        Proposal proposal = service.propose(" Brumes ", " Magie ", TEXT,
                Arrays.asList(field("Portée", FieldType.TEXT), field("Coût", FieldType.NUMBER),
                        field("Blason", FieldType.IMAGE), field(" ", FieldType.TEXT), field("portée", FieldType.TEXT), null),
                Arrays.asList(" Bouclier ", " ", null));

        verify(proposer).extract("Brumes", "Magie", TEXT,
                List.of(new SpellField("Portée", false), new SpellField("Coût", true)), List.of("Bouclier"));
        assertThat(proposal.dropped()).isZero();
        assertThat(proposal.spells()).extracting(ProposedSpell::name).containsExactly("éclair de givre", "Voile de brume");
        ProposedSpell frost = proposal.spells().get(0);
        assertThat(frost.level()).isEqualTo("1");
        assertThat(frost.description()).isEqualTo("Un trait de givre.");
        // Valeurs rangées sous le nom exact du champ ; clé hors modèle ignorée.
        assertThat(frost.values()).containsExactly(Map.entry("Portée", "18 m"), Map.entry("Coût", "1"));
        assertThat(frost.excerpt()).isEqualTo(FROST);
    }

    @Test
    void validate_ecarteUnSortDontLeNomOuLePassageNeFigurePasDansLeTexte() {
        List<SpellCandidate> candidates = new ArrayList<>();
        candidates.add(candidate("Éclair de givre", FROST));
        candidates.add(candidate("Boule de feu", FROST));                                   // nom absent du texte
        candidates.add(candidate("Voile de brume", "La brume protège le lanceur des tirs")); // passage reformulé
        candidates.add(candidate("Voile de brume", "trop court"));
        candidates.add(new SpellCandidate("Voile de brume", "", "", "Un effet.", Map.of(), " "));
        candidates.add(candidate("un", FROST));                                              // nom trop court
        candidates.add(new SpellCandidate(" ", "", "", "Un effet.", Map.of(), FROST));       // incomplet : ignoré
        candidates.add(new SpellCandidate("Voile de brume", "", "", " ", Map.of(), VEIL));   // incomplet : ignoré
        candidates.add(null);

        Proposal proposal = SpellProposalService.validate(candidates, TEXT, List.of(), List.of());

        assertThat(proposal.spells()).extracting(ProposedSpell::name).containsExactly("Éclair de givre");
        assertThat(proposal.dropped()).isEqualTo(5);
    }

    @Test
    void validate_accepteUnPassageQuiCourtSurPlusieursLignesDuTexte() {
        // Un sort dont le titre porte aussi son coût (« Shadow Trap 1 Action ») : sa description
        // s'ouvre sur « 1 Action », trop court pour faire foi. Le Brain cite donc le début de la
        // description sur plusieurs lignes, réunies par une espace.
        String rules = "TIER 1\n\n### Shadow Trap 1 Action\n\n"
                + "Reaction: When an enemy moves next to an ally within Reach 8.\n\nDamage: 2d12.";
        List<SpellCandidate> candidates = List.of(
                new SpellCandidate("Shadow Trap", "1", "", "TIER 1\n\n1 Action\n\nReaction: When an enemy moves.",
                        Map.of(), "1 Action Reaction: When an enemy moves next to an ally within Reach 8."),
                new SpellCandidate("Shadow Trap bis", "1", "", "1 Action", Map.of(), "1 Action"));

        Proposal proposal = SpellProposalService.validate(candidates, rules, List.of(), List.of());

        assertThat(proposal.spells()).extracting(ProposedSpell::name).containsExactly("Shadow Trap");
        assertThat(proposal.dropped()).isEqualTo(1);
    }

    @Test
    void validate_neReproposePasUnSortConnuOuRepete_sansLeCompterCommeEcarte() {
        Proposal proposal = SpellProposalService.validate(
                List.of(candidate("ÉCLAIR DE GIVRE", FROST), candidate("Voile de brume", VEIL),
                        candidate("voile de brume", VEIL)),
                TEXT, List.of(), List.of("Éclair de givre"));

        assertThat(proposal.spells()).extracting(ProposedSpell::name).containsExactly("Voile de brume");
        assertThat(proposal.dropped()).isZero();
    }

    @Test
    void validate_unChampNombreNeGardeQuUnNombre() {
        List<SpellField> fields = List.of(new SpellField("Coût", true), new SpellField("Portée", false));
        Proposal proposal = SpellProposalService.validate(List.of(
                        new SpellCandidate("Éclair de givre", "", "", "Un effet.",
                                Map.of("Coût", "1 point de brume", "Portée", " "), FROST),
                        new SpellCandidate("Voile de brume", "", "", "Un effet.", Map.of("Coût", "2,5"), VEIL)),
                TEXT, fields, List.of());

        assertThat(proposal.spells().get(0).values()).isEmpty();
        assertThat(proposal.spells().get(1).values()).containsExactly(Map.entry("Coût", "2,5"));
    }

    @Test
    void validate_tolereUneReponseVideEtBorneLeNombreDeSorts() {
        assertThat(SpellProposalService.validate(null, TEXT, List.of(), List.of()).spells()).isEmpty();

        StringBuilder text = new StringBuilder();
        List<SpellCandidate> many = new ArrayList<>();
        for (int i = 0; i < SpellProposalService.MAX_SPELLS + 5; i++) {
            String excerpt = "Le sort numéro " + i + " fait un effet remarquable.";
            text.append("### Sort ").append(i).append("x\n").append(excerpt).append("\n\n");
            many.add(candidate("Sort " + i + "x", excerpt));
        }
        assertThat(SpellProposalService.validate(many, text.toString(), List.of(), List.of()).spells())
                .hasSize(SpellProposalService.MAX_SPELLS);
    }

    @Test
    void propose_sansTexteOuAvecUnMorceauTropLong_estRefuseSansAppelerLIA() {
        assertThatThrownBy(() -> service.propose("Brumes", "Magie", "  ", List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.propose("Brumes", "Magie",
                "x".repeat(SpellProposalService.MAX_TEXT_CHARS + 1), List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("trop long");
        verifyNoInteractions(proposer);
    }

    @Test
    void propose_tolereLesValeursAbsentes() {
        when(proposer.extract(any(), any(), any(), any(), any())).thenReturn(null);

        Proposal proposal = service.propose(null, null, TEXT, null, null);

        verify(proposer).extract("", "", TEXT, List.of(), List.of());
        assertThat(proposal.spells()).isEmpty();
        assertThat(proposal.dropped()).isZero();
    }
}
