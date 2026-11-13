package com.loremind.application.gamesystemcontext;

import com.loremind.application.gamesystemcontext.RuleTrainingService.Options;
import com.loremind.application.gamesystemcontext.RuleTrainingService.Series;
import com.loremind.application.gamesystemcontext.RuleTrainingService.Status;
import com.loremind.domain.campaigncontext.Campaign;
import com.loremind.domain.campaigncontext.bestiary.Enemy;
import com.loremind.domain.campaigncontext.ports.ArcRepository;
import com.loremind.domain.campaigncontext.ports.CampaignRepository;
import com.loremind.domain.campaigncontext.ports.ChapterRepository;
import com.loremind.domain.campaigncontext.ports.EnemyRepository;
import com.loremind.domain.campaigncontext.ports.SceneRepository;
import com.loremind.domain.campaigncontext.structure.Arc;
import com.loremind.domain.campaigncontext.structure.ArcType;
import com.loremind.domain.campaigncontext.structure.Chapter;
import com.loremind.domain.campaigncontext.structure.Room;
import com.loremind.domain.campaigncontext.structure.Scene;
import com.loremind.domain.campaigncontext.structure.SceneType;
import com.loremind.domain.gamesystemcontext.GameSystem;
import com.loremind.domain.gamesystemcontext.RuleDrill;
import com.loremind.domain.gamesystemcontext.RuleDrillReview;
import com.loremind.domain.gamesystemcontext.RuleDrillReview.Verdict;
import com.loremind.domain.gamesystemcontext.ports.GameSystemRepository;
import com.loremind.domain.gamesystemcontext.ports.RuleTrainingCoach;
import com.loremind.domain.gamesystemcontext.ports.RuleTrainingCoach.DrillCandidate;
import com.loremind.domain.gamesystemcontext.ports.RuleTrainingCoach.SceneBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Entraînement aux règles : ce que l'écran propose, quelles règles et quelles scènes partent
 * vers l'IA, et ce qui est gardé de sa réponse (un extrait absent des règles écarte la situation).
 */
class RuleTrainingServiceTest {

    private static final String RULES = """
            Préambule ignoré.

            ## Combat
            Une attaque réussit si le jet **dépasse la Garde** de la cible.
            Un coup critique double les dégâts.

            ## Repos
            Une nuit complète rend tous les points de vie.

            ## Création de personnage
            Répartissez six points entre les Traits.

            ## Section vide
            """;

    private final CampaignRepository campaigns = mock(CampaignRepository.class);
    private final ArcRepository arcs = mock(ArcRepository.class);
    private final ChapterRepository chapters = mock(ChapterRepository.class);
    private final SceneRepository scenes = mock(SceneRepository.class);
    private final EnemyRepository enemies = mock(EnemyRepository.class);
    private final GameSystemRepository systems = mock(GameSystemRepository.class);
    private final RuleTrainingCoach coach = mock(RuleTrainingCoach.class);

    /** Le dernier morceau d'une section trop longue : assez pour vérifier qu'un morceau est choisi. */
    private final RuleTrainingService service = new RuleTrainingService(
            campaigns, arcs, chapters, scenes, enemies, systems, () -> "fr", coach, bound -> bound - 1);

    private final Scene crypt = Scene.builder().id("s1").name("La crypte").chapterId("ch1").order(2)
            .type(SceneType.ENCOUNTER).location("Sous la chapelle").enemies("Deux gardes")
            .enemyIds(List.of("e1")).gmSecretNotes("Le garde est corrompu.")
            .rooms(List.of(Room.builder().name("Nef").traps("Dalle piégée").build())).build();
    private final Scene inn = Scene.builder().id("s2").name("L'auberge").chapterId("ch1").order(1).build();
    private final Scene foreign = Scene.builder().id("s9").name("Ailleurs").chapterId("ch9").build();

    @BeforeEach
    void campaign() {
        when(campaigns.findById("c1")).thenReturn(Optional.of(Campaign.builder().id("c1").gameSystemId("g1").build()));
        when(systems.findById("g1")).thenReturn(Optional.of(
                GameSystem.builder().id("g1").name("Brumes").rulesMarkdown(RULES).build()));
        Arc arc = Arc.builder().id("a1").campaignId("c1").order(1).build();
        Arc sideQuests = Arc.builder().id("a2").campaignId("c1").order(2).type(ArcType.SYSTEM).build();
        Chapter chapter = Chapter.builder().id("ch1").arcId("a1").name("Le prieuré").order(1).build();
        Chapter empty = Chapter.builder().id("ch2").arcId("a1").name("Sans scène").order(2).build();
        Chapter quest = Chapter.builder().id("ch3").arcId("a2").name("La dette").order(1).build();
        when(arcs.findByCampaignId("c1")).thenReturn(List.of(sideQuests, arc));
        when(arcs.findById("a1")).thenReturn(Optional.of(arc));
        when(arcs.findById("a9")).thenReturn(Optional.of(Arc.builder().id("a9").campaignId("autre").build()));
        when(chapters.findByArcId("a1")).thenReturn(List.of(empty, chapter));
        when(chapters.findByArcId("a2")).thenReturn(List.of(quest));
        when(chapters.findById("ch1")).thenReturn(Optional.of(chapter));
        when(chapters.findById("ch9")).thenReturn(Optional.of(Chapter.builder().id("ch9").arcId("a9").build()));
        when(scenes.findByChapterId("ch1")).thenReturn(List.of(crypt, inn));
        when(scenes.findByChapterId("ch3")).thenReturn(List.of(Scene.builder().id("s3").name("Le prêteur").type(null).build()));
        when(scenes.findById("s1")).thenReturn(Optional.of(crypt));
        when(scenes.findById("s2")).thenReturn(Optional.of(inn));
        when(scenes.findById("s9")).thenReturn(Optional.of(foreign));
        when(enemies.findById("e1")).thenReturn(Optional.of(Enemy.builder().id("e1").name("Garde du prieuré").build()));
    }

    private static Map<String, String> sections(String... titlesAndContents) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < titlesAndContents.length; i += 2) {
            out.put(titlesAndContents[i], titlesAndContents[i + 1]);
        }
        return out;
    }

    // --- options ---------------------------------------------------------------------------

    @Test
    void options_listeLesSectionsNonVidesEtLesAventuresDansLOrdre() {
        Options options = service.options("c1");

        assertThat(options.status()).isEqualTo(Status.READY);
        assertThat(options.gameSystemId()).isEqualTo("g1");
        assertThat(options.gameSystemName()).isEqualTo("Brumes");
        assertThat(options.sections()).extracting("title")
                .containsExactly("Combat", "Repos", "Création de personnage");
        assertThat(options.sections().get(0).suggestedFor()).containsExactly(SceneType.ENCOUNTER);
        assertThat(options.sections().get(1).suggestedFor()).isEmpty();
        assertThat(options.adventures()).extracting("name").containsExactly("Le prieuré", "La dette");
        assertThat(options.adventures().get(0).scenes()).extracting("name").containsExactly("L'auberge", "La crypte");
        assertThat(options.adventures().get(0).sideQuest()).isFalse();
        assertThat(options.adventures().get(1).sideQuest()).isTrue();
        assertThat(options.adventures().get(1).scenes().get(0).type()).isEqualTo(SceneType.GENERIC);
    }

    // --- langue des sections ---------------------------------------------------------------

    private static final String FRENCH_TEXT =
            "Une attaque réussit si le jet dépasse la Garde de la cible, et les dégâts sont lus sur le dé.";
    private static final String ENGLISH_TEXT =
            "An attack hits if the roll is higher than the Guard of the target, and you read the damage on the die.";
    /** Onglet français qui contient surtout le livre en version originale. */
    private static final String MIXED_RULES =
            "## Combat\n" + ENGLISH_TEXT + "\n\n## Attack\n" + ENGLISH_TEXT + "\n\n## Réactions\n" + FRENCH_TEXT
                    + "\n\n## Table\n1d6 | 2d6 | 3d6";

    private RuleTrainingService serviceIn(String language) {
        return new RuleTrainingService(campaigns, arcs, chapters, scenes, enemies, systems, () -> language, coach,
                bound -> 0);
    }

    @Test
    void options_signaleLesSectionsRedigeesDansLAutreLangue() {
        when(systems.findById("g1")).thenReturn(Optional.of(
                GameSystem.builder().id("g1").name("Brumes").rulesMarkdown(MIXED_RULES).build()));

        // En français : le texte anglais est écarté, même sous un titre français ; un tableau reste.
        assertThat(serviceIn("fr").options("c1").sections()).extracting("title", "otherLanguage").containsExactly(
                tuple("Combat", true), tuple("Attack", true), tuple("Réactions", false), tuple("Table", false));
        // En anglais (onglet anglais vide, repli sur le français) : l'inverse.
        assertThat(serviceIn("en").options("c1").sections()).extracting("title", "otherLanguage").containsExactly(
                tuple("Combat", false), tuple("Attack", false), tuple("Réactions", true), tuple("Table", false));
    }

    @Test
    void otherLanguageTitles_desReglesDansUneSeuleLangueRestentProposeesEnEntier() {
        Map<String, String> english = sections("Combat", ENGLISH_TEXT, "Rest", ENGLISH_TEXT);

        assertThat(RuleTrainingService.otherLanguageTitles(english, "fr")).isEmpty();
        assertThat(RuleTrainingService.otherLanguageTitles(english, "en")).isEmpty();
        assertThat(RuleTrainingService.otherLanguageTitles(sections("Combat", ENGLISH_TEXT, "Repos", FRENCH_TEXT), "fr"))
                .containsExactly("Combat");
    }

    @Test
    void prepare_sansChoix_laisseLesSectionsDeLAutreLangue_maisLesPrendSiEllesSontDemandees() {
        when(systems.findById("g1")).thenReturn(Optional.of(
                GameSystem.builder().id("g1").name("Brumes").rulesMarkdown(MIXED_RULES).build()));
        when(coach.prepare(any(), any(), any(), anyInt(), any())).thenReturn(null);

        // La scène de rencontre conseille « Combat », rédigée en anglais : on retombe sur le français.
        assertThat(serviceIn("fr").prepare("c1", List.of("s1"), null, null).sections())
                .containsExactly("Réactions", "Table");
        assertThat(serviceIn("fr").prepare("c1", List.of(), List.of("Attack"), null).sections())
                .containsExactly("Attack");
        assertThat(serviceIn("en").prepare("c1", List.of("s1"), null, null).sections())
                .containsExactly("Combat");
    }

    @Test
    void inLanguage_ecarteUneCitationRedigeeDansLAutreLangue_saufDansUneSectionChoisieEnConnaissanceDeCause() {
        RuleDrill french = new RuleDrill(null, "", "Situation A", "Réactions", FRENCH_TEXT, "Lecture.");
        RuleDrill english = new RuleDrill(null, "", "Situation B", "Réactions", ENGLISH_TEXT, "Lecture.");
        RuleDrill chosen = new RuleDrill(null, "", "Situation C", "Attack", ENGLISH_TEXT, "Lecture.");
        RuleDrill tooShort = new RuleDrill(null, "", "Situation D", "Réactions", "Garde 12, dégâts 1d6+2, portée 6", "Lecture.");
        List<RuleDrill> drills = List.of(french, english, chosen, tooShort);

        assertThat(RuleTrainingService.inLanguage(drills, Set.of("Attack"), "fr"))
                .containsExactly(french, chosen, tooShort);
        assertThat(RuleTrainingService.inLanguage(drills, Set.of(), "en"))
                .containsExactly(english, chosen, tooShort);
    }

    @Test
    void options_sansSystemeOuSansRegles_leDit() {
        when(campaigns.findById("c2")).thenReturn(Optional.of(Campaign.builder().id("c2").build()));
        when(campaigns.findById("c3")).thenReturn(Optional.of(Campaign.builder().id("c3").gameSystemId("g3").build()));
        when(systems.findById("g3")).thenReturn(Optional.of(GameSystem.builder().id("g3").name("Vide").build()));

        assertThat(service.options("c2").status()).isEqualTo(Status.NO_SYSTEM);
        assertThat(service.options("c3").status()).isEqualTo(Status.NO_RULES);
        assertThat(service.options("c3").gameSystemId()).isEqualTo("g3");
        assertThatThrownBy(() -> service.options("inconnue")).isInstanceOf(IllegalArgumentException.class);
    }

    // --- prepare ---------------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    void prepare_envoieLesSectionsChoisiesEtLesScenesDeLaCampagne_etGardeLesExtraitsRetrouves() {
        when(coach.prepare(any(), any(), any(), anyInt(), any())).thenReturn(List.of(
                new DrillCandidate(1, " Un joueur frappe le garde. Que demandez-vous ? ", "combat",
                        "Une attaque réussit si le jet dépasse la Garde de la cible.", " Jet contre la Garde. "),
                new DrillCandidate(1, "Un joueur invente une botte secrète.", "Combat",
                        "Une botte secrète inflige trois dégâts de plus.", "Ajoutez trois dégâts."),
                new DrillCandidate(7, "Le groupe dort au prieuré.", "Combat",
                        "Une nuit complète rend tous les points de vie.", "Rendez tous les points de vie.")));

        Series series = service.prepare("c1", Arrays.asList("s1", "s9", "s1", null, "inconnue"),
                List.of("repos", "Combat", "Inconnue"), Arrays.asList(" Déjà posée ", " ", null));

        ArgumentCaptor<Map<String, String>> sent = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<List<SceneBrief>> briefs = ArgumentCaptor.forClass(List.class);
        verify(coach).prepare(eq("Brumes"), sent.capture(), briefs.capture(),
                eq(RuleTrainingService.DRILL_COUNT), eq(List.of("Déjà posée")));
        assertThat(sent.getValue().keySet()).containsExactly("Repos", "Combat");
        assertThat(briefs.getValue()).hasSize(1);
        SceneBrief brief = briefs.getValue().get(0);
        assertThat(brief.name()).isEqualTo("La crypte");
        assertThat(brief.kind()).isEqualTo("rencontre ou combat");
        assertThat(brief.text()).contains("Lieu : Sous la chapelle", "Adversaires : Deux gardes — Garde du prieuré",
                "Pièces : Nef — Dalle piégée", "Notes du MJ : Le garde est corrompu.");

        assertThat(series.gameSystemName()).isEqualTo("Brumes");
        assertThat(series.sections()).containsExactly("Repos", "Combat");
        assertThat(series.dropped()).isEqualTo(1);
        assertThat(series.drills()).containsExactly(
                new RuleDrill("s1", "La crypte", "Un joueur frappe le garde. Que demandez-vous ?", "Combat",
                        "Une attaque réussit si le jet dépasse la Garde de la cible.", "Jet contre la Garde."),
                new RuleDrill(null, "", "Le groupe dort au prieuré.", "Repos",
                        "Une nuit complète rend tous les points de vie.", "Rendez tous les points de vie."));
    }

    @Test
    @SuppressWarnings("unchecked")
    void prepare_sansChoix_prendLesSectionsConseilleesPourLesScenes_sinonToutes() {
        when(coach.prepare(any(), any(), any(), anyInt(), any())).thenReturn(null);

        Series encounter = service.prepare("c1", List.of("s1"), null, null);
        Series generic = service.prepare("c1", List.of(), List.of(), List.of());

        assertThat(encounter.sections()).containsExactly("Combat");
        assertThat(generic.sections()).containsExactly("Combat", "Repos", "Création de personnage");
        assertThat(encounter.drills()).isEmpty();
        assertThat(encounter.dropped()).isZero();
        ArgumentCaptor<List<SceneBrief>> briefs = ArgumentCaptor.forClass(List.class);
        verify(coach).prepare(any(), eq(sections(
                "Combat", "Une attaque réussit si le jet **dépasse la Garde** de la cible.\nUn coup critique double les dégâts.",
                "Repos", "Une nuit complète rend tous les points de vie.",
                "Création de personnage", "Répartissez six points entre les Traits.")), briefs.capture(), anyInt(), any());
        assertThat(briefs.getValue()).isEmpty();
    }

    @Test
    void prepare_sansSystemeOuSansRegles_estRefuseSansAppelerLIA() {
        when(campaigns.findById("c2")).thenReturn(Optional.of(Campaign.builder().id("c2").build()));
        when(campaigns.findById("c3")).thenReturn(Optional.of(Campaign.builder().id("c3").gameSystemId("g3").build()));
        when(systems.findById("g3")).thenReturn(Optional.of(GameSystem.builder().id("g3").rulesMarkdown("Sans titre.").build()));

        assertThatThrownBy(() -> service.prepare("c2", null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.prepare("c3", null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.prepare("x", null, null, null)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(coach);
    }

    // --- choix des sections ----------------------------------------------------------------

    @Test
    void selectSections_respecteLOrdreDemandeEtLeBudget() {
        String big = "x".repeat(RuleTrainingService.MAX_SECTION_CHARS);
        Map<String, String> all = sections("A", big, "B", big, "C", big, "D", "court", "E", " ");

        Map<String, String> selected = RuleTrainingService.selectSections(all, List.of("E", "C", "A", "B", "D"), b -> 0);

        assertThat(selected.keySet()).containsExactly("C", "A", "B");
        assertThat(selected.get("B")).hasSize(RuleTrainingService.MAX_RULES_CHARS - 2 * RuleTrainingService.MAX_SECTION_CHARS);
    }

    @Test
    void selectSections_uneSectionTropLongueEstParcourueParMorceaux() {
        String first = "a".repeat(6_000);
        String second = "b".repeat(6_000);
        Map<String, String> all = sections("Combat", first + "\n\n" + second);

        assertThat(RuleTrainingService.selectSections(all, List.of("Combat"), b -> 0)).containsEntry("Combat", first);
        assertThat(RuleTrainingService.selectSections(all, List.of("Combat"), b -> b - 1)).containsEntry("Combat", second);
    }

    @Test
    void windows_coupeAuxLignesVidesEtTrancheUnParagrapheTropLong() {
        assertThat(RuleTrainingService.windows("un\n\ndeux\n \ntrois", 9)).containsExactly("un\n\ndeux", "trois");
        assertThat(RuleTrainingService.windows("abcdefghij\n\nk", 4)).containsExactly("abcd", "efgh", "ij", "k");
        assertThat(RuleTrainingService.windows("   ", 4)).containsExactly("   ");
    }

    // --- vérification des extraits ---------------------------------------------------------

    @Test
    void contains_tolereLaMiseEnFormeMaisPasLaReformulation() {
        String rules = RuleTrainingService.normalize(
                "Une attaque réussit si le jet **dépasse la Garde**\n de la cible. Un « coup critique » double l’effet.");

        assertThat(RuleTrainingService.contains(rules, "une attaque réussit si le jet dépasse la garde de la cible")).isTrue();
        assertThat(RuleTrainingService.contains(rules, "\"Un coup critique double l'effet.\"")).isTrue();
        assertThat(RuleTrainingService.contains(rules, "Une attaque réussit si le jet […] Un coup critique double l'effet.")).isTrue();
        assertThat(RuleTrainingService.contains(rules, "Un coup critique double l'effet... Une attaque réussit si le jet")).isFalse();
        assertThat(RuleTrainingService.contains(rules, "Une attaque réussit quand le jet bat la Garde de la cible.")).isFalse();
        assertThat(RuleTrainingService.contains(rules, "la Garde")).as("trop court pour prouver quoi que ce soit").isFalse();
    }

    @Test
    void validate_ecarteLesDoublonsLesExtraitsTropLongsEtLesEntreesIncompletes() {
        Map<String, String> sent = sections("Combat", "Une attaque réussit si le jet dépasse la Garde de la cible. " + "z".repeat(2_000));
        String excerpt = "Une attaque réussit si le jet dépasse la Garde de la cible.";

        List<RuleDrill> drills = RuleTrainingService.validate(Arrays.asList(
                new DrillCandidate(0, "Un joueur frappe.", "Ailleurs", excerpt, "Jet contre la Garde."),
                new DrillCandidate(0, "un joueur FRAPPE.", "Combat", excerpt, "Jet contre la Garde."),
                new DrillCandidate(0, "Trop long.", "Combat", excerpt + " " + "z".repeat(1_600), "R"),
                new DrillCandidate(0, " ", "Combat", excerpt, "R"),
                new DrillCandidate(0, "Sans corrigé.", "Combat", excerpt, null),
                null), sent, List.of());

        assertThat(drills).containsExactly(
                new RuleDrill(null, "", "Un joueur frappe.", "Combat", excerpt, "Jet contre la Garde."));
    }

    // --- review ----------------------------------------------------------------------------

    @Test
    void review_envoieLaSectionEtLaReponse() {
        RuleDrillReview expected = new RuleDrillReview(Verdict.PARTIAL, "Il manque la Garde.");
        when(coach.review(any(), any(), any(), any(), any(), any(), any())).thenReturn(expected);

        RuleDrillReview review = service.review("c1", " combat ", " Un joueur frappe. ",
                "Une attaque réussit", null, "  Je demande un jet.  ");

        assertThat(review).isEqualTo(expected);
        verify(coach).review("Brumes", "Combat",
                "Une attaque réussit si le jet **dépasse la Garde** de la cible.\nUn coup critique double les dégâts.",
                "Un joueur frappe.", "Une attaque réussit", "", "Je demande un jet.");
    }

    @Test
    void review_sansReponseOuSectionDisparue_estRefuseSansAppelerLIA() {
        assertThatThrownBy(() -> service.review("c1", "Combat", "S", "E", "R", "  "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.review("c1", "Magie", "S", "E", "R", "Ma décision"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(coach);
    }

    @Test
    void windowAround_choisitLeMorceauQuiContientLExtrait() {
        String excerpt = "Une attaque réussit si le jet dépasse la Garde de la cible.";
        String content = "a".repeat(8_990) + "\n\n" + excerpt + "\n\n" + "b".repeat(8_000);

        assertThat(RuleTrainingService.windowAround("court", excerpt)).isEqualTo("court");
        assertThat(RuleTrainingService.windowAround(content, excerpt)).startsWith(excerpt);
        assertThat(RuleTrainingService.windowAround(content, "Un passage introuvable dans la section.")).startsWith("aaa");
    }
}
