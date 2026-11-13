package com.loremind.application.campaigncontext;

import com.loremind.domain.campaigncontext.Campaign;
import com.loremind.domain.campaigncontext.ports.ArcRepository;
import com.loremind.domain.campaigncontext.ports.CampaignRepository;
import com.loremind.domain.campaigncontext.ports.ChapterRepository;
import com.loremind.domain.campaigncontext.bestiary.Npc;
import com.loremind.domain.campaigncontext.bestiary.NpcStory;
import com.loremind.domain.campaigncontext.ports.NpcRepository;
import com.loremind.domain.campaigncontext.ports.QuestRepository;
import com.loremind.domain.campaigncontext.ports.SceneRepository;
import com.loremind.domain.campaigncontext.quest.Quest;
import com.loremind.domain.campaigncontext.readiness.ReadinessEntityType;
import com.loremind.domain.campaigncontext.structure.Arc;
import com.loremind.domain.campaigncontext.structure.ArcType;
import com.loremind.domain.campaigncontext.structure.Chapter;
import com.loremind.domain.campaigncontext.structure.Room;
import com.loremind.domain.campaigncontext.structure.RoomBranch;
import com.loremind.domain.campaigncontext.structure.Scene;
import com.loremind.domain.campaigncontext.structure.SceneBranch;
import com.loremind.domain.campaigncontext.structure.SceneType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * Test unitaire pour {@link WritingReviewService} (Mentor d'écriture, phase M2).
 * Chaque règle WRITE-xxx a son cas positif ET un cas qui ne doit PAS la déclencher
 * (le mentor doit rester sobre : un faux positif décourage le débutant).
 */
@ExtendWith(MockitoExtension.class)
class WritingReviewServiceTest {

    private static final String CAMP = "camp";

    @Mock private CampaignRepository campaignRepository;
    @Mock private ArcRepository arcRepository;
    @Mock private ChapterRepository chapterRepository;
    @Mock private SceneRepository sceneRepository;
    @Mock private QuestRepository questRepository;
    @Mock private NpcRepository npcRepository;

    @InjectMocks private WritingReviewService service;

    // --- helpers ---

    private static Arc arc(String id, ArcType type) {
        return Arc.builder().id(id).name(id).campaignId(CAMP).type(type).order(0).stakes("Le village brûle").build();
    }

    private static Chapter chapter(String id, String arcId) {
        return Chapter.builder().id(id).name(id).arcId(arcId).order(0).narrativeStakes("Un allié en danger").build();
    }

    /** Scène « propre » : typée, avec un choix décrit (ne déclenche aucune règle seule). */
    private static Scene.SceneBuilder scene(String id, int order) {
        return Scene.builder().id(id).name(id).chapterId("chap").order(order)
                .type(SceneType.NPC).choicesConsequences("Convaincre ou menacer");
    }

    private void tree(Arc arc, Chapter chapter, List<Scene> scenes) {
        when(arcRepository.findByCampaignId(CAMP)).thenReturn(List.of(arc));
        when(chapterRepository.findByArcId(arc.getId())).thenReturn(List.of(chapter));
        when(sceneRepository.findByChapterId(chapter.getId())).thenReturn(scenes);
    }

    private void tree(List<Scene> scenes) {
        tree(arc("arc", ArcType.HUB), chapter("chap", "arc"), scenes);
    }

    private Set<String> ruleIds() {
        return service.review(CAMP).remarks().stream().map(WritingRemark::ruleId).collect(Collectors.toSet());
    }

    private WritingRemark remark(String ruleId) {
        return service.review(CAMP).remarks().stream().filter(r -> r.ruleId().equals(ruleId))
                .findFirst().orElseThrow(() -> new AssertionError("Règle absente : " + ruleId));
    }

    @Test
    void emptyCampaign_hasNoRemark() {
        assertTrue(service.review(CAMP).remarks().isEmpty());
    }

    @Test
    void wellWrittenChapter_hasNoRemark() {
        tree(List.of(scene("s1", 0).build(), scene("s2", 1).type(SceneType.LOCATION).build()));
        assertTrue(service.review(CAMP).remarks().isEmpty());
    }

    // --- WRITE-001 : couloir ---

    @Test
    void corridor_threeScenesWithoutChoiceNorBranch() {
        tree(List.of(
                scene("s1", 0).choicesConsequences(null).build(),
                scene("s2", 1).choicesConsequences(null).type(SceneType.LOCATION).build(),
                scene("s3", 2).choicesConsequences(null).build()));

        WritingRemark r = remark("WRITE-001-CORRIDOR");
        assertEquals(ReadinessEntityType.CHAPTER, r.entityType());
        assertEquals("3", r.params().get("count"));
    }

    @Test
    void corridor_notRaised_whenOneSceneOffersAChoice() {
        tree(List.of(
                scene("s1", 0).choicesConsequences(null).build(),
                scene("s2", 1).type(SceneType.LOCATION).build(),
                scene("s3", 2).choicesConsequences(null).build()));
        assertFalse(ruleIds().contains("WRITE-001-CORRIDOR"));
    }

    // --- WRITE-002 : faux carrefour ---

    @Test
    void fakeChoice_allBranchesLeadToSameScene() {
        Scene target = scene("s2", 1).name("La crypte").type(SceneType.LOCATION).build();
        tree(List.of(
                scene("s1", 0).branches(List.of(SceneBranch.of("A", "s2"), SceneBranch.of("B", "s2"))).build(),
                target));

        WritingRemark r = remark("WRITE-002-FAKE-CHOICE");
        assertEquals("s1", r.entityId());
        assertEquals("La crypte", r.params().get("target"));
        assertEquals("2", r.params().get("count"));
    }

    @Test
    void fakeChoice_notRaised_whenBranchesDiverge() {
        tree(List.of(
                scene("s1", 0).branches(List.of(SceneBranch.of("A", "s2"), SceneBranch.of("B", "s3"))).build(),
                scene("s2", 1).type(SceneType.LOCATION).build(),
                scene("s3", 2).build()));
        assertFalse(ruleIds().contains("WRITE-002-FAKE-CHOICE"));
    }

    // --- WRITE-003 : révélation à chemin unique ---

    @Test
    void singleClue_revelationReachableByOnePath() {
        tree(List.of(
                scene("s1", 0).branches(List.of(SceneBranch.of("A", "rev"))).build(),
                scene("rev", 1).type(SceneType.REVELATION).build()));

        assertEquals("1", remark("WRITE-003-SINGLE-CLUE").params().get("incoming"));
    }

    @Test
    void singleClue_twoPathsAreStillBelowTheThreeClueRule() {
        tree(List.of(
                scene("s1", 0).branches(List.of(SceneBranch.of("A", "rev"))).build(),
                scene("s2", 1).type(SceneType.LOCATION).branches(List.of(SceneBranch.of("B", "rev"))).build(),
                scene("rev", 2).type(SceneType.REVELATION).build()));
        assertEquals("2", remark("WRITE-003-SINGLE-CLUE").params().get("incoming"));
    }

    @Test
    void singleClue_notRaised_withThreeVariedPaths() {
        tree(List.of(
                scene("s1", 0).branches(List.of(SceneBranch.of("A", "rev"))).build(),
                scene("s2", 1).type(SceneType.LOCATION).branches(List.of(SceneBranch.of("B", "rev"))).build(),
                scene("s3", 2).type(SceneType.EVENT).branches(List.of(SceneBranch.of("C", "rev"))).build(),
                scene("rev", 3).type(SceneType.REVELATION).build()));
        assertFalse(ruleIds().contains("WRITE-003-SINGLE-CLUE"));
        assertFalse(ruleIds().contains("WRITE-015-SAME-SOURCE-CLUES"));
    }

    @Test
    void singleClue_notRaised_inChapterWithoutAnyLink() {
        tree(List.of(scene("s1", 0).build(), scene("rev", 1).type(SceneType.REVELATION).build()));
        assertFalse(ruleIds().contains("WRITE-003-SINGLE-CLUE"));
    }

    // --- WRITE-004 : rythme monotone ---

    @Test
    void monotonousPacing_threeFightsInARow() {
        tree(List.of(
                scene("s1", 0).type(SceneType.ENCOUNTER).build(),
                scene("s2", 1).enemies("Deux gobelins").build(),
                scene("s3", 2).combatDifficulty("Difficile").build(),
                scene("s4", 3).type(SceneType.LOCATION).build()));

        WritingRemark r = remark("WRITE-004-MONOTONOUS-PACING");
        assertEquals("COMBAT", r.params().get("kind"));
        assertEquals("3", r.params().get("count"));
    }

    @Test
    void monotonousPacing_notRaised_whenVaried_orUntyped() {
        tree(List.of(
                scene("s1", 0).type(SceneType.ENCOUNTER).build(),
                scene("s2", 1).type(SceneType.NPC).build(),
                scene("s3", 2).type(SceneType.ENCOUNTER).build(),
                scene("s4", 3).type(SceneType.GENERIC).build(),
                scene("s5", 4).type(SceneType.GENERIC).build(),
                scene("s6", 5).type(SceneType.GENERIC).build()));
        assertFalse(ruleIds().contains("WRITE-004-MONOTONOUS-PACING"));
    }

    // --- WRITE-005 : sans enjeu ---

    @Test
    void noStakes_onChapterAndArc() {
        Arc a = Arc.builder().id("arc").name("Arc").campaignId(CAMP).type(ArcType.LINEAR).order(0).build();
        Chapter c = Chapter.builder().id("chap").name("Chap").arcId("arc").order(0).build();
        tree(a, c, List.of(scene("s1", 0).branches(List.of(SceneBranch.of("A", "s1"))).build()));

        List<WritingRemark> remarks = service.review(CAMP).remarks().stream()
                .filter(r -> r.ruleId().equals("WRITE-005-NO-STAKES")).toList();
        assertEquals(Set.of(ReadinessEntityType.ARC, ReadinessEntityType.CHAPTER),
                remarks.stream().map(WritingRemark::entityType).collect(Collectors.toSet()));
    }

    @Test
    void noStakes_notRaised_onEmptyArc_norOnSystemArc() {
        Arc empty = Arc.builder().id("empty").name("Vide").campaignId(CAMP).type(ArcType.LINEAR).order(0).build();
        Arc system = Arc.builder().id("sys").name("Quêtes libres").campaignId(CAMP).type(ArcType.SYSTEM).order(9999).build();
        Chapter container = Chapter.builder().id("box").name("Q").arcId("sys").order(0).build();
        when(arcRepository.findByCampaignId(CAMP)).thenReturn(List.of(empty, system));
        when(chapterRepository.findByArcId("empty")).thenReturn(List.of());
        when(chapterRepository.findByArcId("sys")).thenReturn(List.of(container));
        when(sceneRepository.findByChapterId("box")).thenReturn(List.of(scene("s1", 0).build()));

        assertFalse(ruleIds().contains("WRITE-005-NO-STAKES"));
    }

    @Test
    void noStakes_raisedOnHubArcCarriedByQuests() {
        Arc hub = Arc.builder().id("hub").name("Hub").campaignId(CAMP).type(ArcType.HUB).order(0).build();
        when(arcRepository.findByCampaignId(CAMP)).thenReturn(List.of(hub));
        when(questRepository.findByCampaignId(CAMP))
                .thenReturn(List.of(Quest.builder().id("q").campaignId(CAMP).arcId("hub").build()));

        assertEquals(ReadinessEntityType.ARC, remark("WRITE-005-NO-STAKES").entityType());
    }

    // --- WRITE-006 / WRITE-007 : narration ---

    @Test
    void longNarration_overThreshold() {
        String text = "a".repeat(WritingReviewService.LONG_NARRATION_CHARS + 1);
        tree(List.of(scene("s1", 0).playerNarration(text).build()));

        assertEquals(String.valueOf(text.length()), remark("WRITE-006-LONG-NARRATION").params().get("chars"));
    }

    @Test
    void narrationDecides_capturesThePhrase_inFrenchAndEnglish() {
        tree(List.of(scene("s1", 0).playerNarration("La porte grince. Vous avez peur et reculez.").build()));
        assertEquals("Vous avez peur", remark("WRITE-007-NARRATION-DECIDES").params().get("phrase"));
    }

    @Test
    void narrationDecides_english() {
        tree(List.of(scene("s1", 0).playerNarration("The door creaks open. You enter the hall.").build()));
        assertEquals("You enter", remark("WRITE-007-NARRATION-DECIDES").params().get("phrase"));
    }

    @Test
    void narration_notRaised_whenDescriptiveAndShort() {
        tree(List.of(scene("s1", 0)
                .playerNarration("La porte grince. Une odeur de cire flotte dans l'air. Que faites-vous ?").build()));
        Set<String> ids = ruleIds();
        assertFalse(ids.contains("WRITE-006-LONG-NARRATION"));
        assertFalse(ids.contains("WRITE-007-NARRATION-DECIDES"));
    }

    // --- WRITE-008 : combat sans but ---

    @Test
    void combatWithoutPurpose() {
        tree(List.of(scene("s1", 0).type(SceneType.ENCOUNTER).choicesConsequences(null).build()));
        assertEquals("s1", remark("WRITE-008-COMBAT-NO-PURPOSE").entityId());
    }

    @Test
    void combatWithoutPurpose_notRaised_whenGmNotesExplainMotives() {
        tree(List.of(scene("s1", 0).type(SceneType.ENCOUNTER).choicesConsequences(null)
                .gmSecretNotes("Ils veulent couler la barque").build()));
        assertFalse(ruleIds().contains("WRITE-008-COMBAT-NO-PURPOSE"));
    }

    // --- WRITE-009 : fin unique ---

    @Test
    void singleEnding_onLastSceneOfLinearArc() {
        tree(arc("arc", ArcType.LINEAR), chapter("chap", "arc"), List.of(
                scene("s1", 0).build(),
                scene("final", 1).type(SceneType.LOCATION).choicesConsequences(null).build()));

        WritingRemark r = remark("WRITE-009-SINGLE-ENDING");
        assertEquals("final", r.entityId());
        assertEquals("arc", r.params().get("arc"));
    }

    @Test
    void singleEnding_notRaised_onHubArc_orWhenFinaleHasChoices() {
        tree(arc("arc", ArcType.HUB), chapter("chap", "arc"),
                List.of(scene("final", 0).choicesConsequences(null).build()));
        assertFalse(ruleIds().contains("WRITE-009-SINGLE-ENDING"));
    }

    // --- WRITE-010 : scènes non typées ---

    @Test
    void untypedScenes_whenMostScenesAreGeneric() {
        List<Scene> scenes = new ArrayList<>(IntStream.range(0, 5)
                .mapToObj(i -> scene("s" + i, i).type(SceneType.GENERIC).build()).toList());
        tree(scenes);
        when(campaignRepository.findById(CAMP))
                .thenReturn(Optional.of(Campaign.builder().id(CAMP).name("Ma campagne").build()));

        WritingRemark r = remark("WRITE-010-UNTYPED-SCENES");
        assertEquals(ReadinessEntityType.CAMPAIGN, r.entityType());
        assertEquals("100", r.params().get("percent"));
        // Remarque de campagne en tête de liste.
        assertEquals("WRITE-010-UNTYPED-SCENES", service.review(CAMP).remarks().get(0).ruleId());
    }

    @Test
    void untypedScenes_notRaised_belowMinimumSceneCount() {
        tree(List.of(scene("s1", 0).type(SceneType.GENERIC).build()));
        assertFalse(ruleIds().contains("WRITE-010-UNTYPED-SCENES"));
    }

    // --- WRITE-011 : scène isolée ---

    private static SceneBranch to(String target) {
        return SceneBranch.of("vers " + target, target);
    }

    @Test
    void isolatedScene_noLinkInNorOut_inALinkedChapter() {
        tree(List.of(
                scene("s1", 0).branches(List.of(to("s2"))).build(),
                scene("s2", 1).type(SceneType.LOCATION).branches(List.of(to("s3"))).build(),
                scene("s3", 2).build(),
                scene("lost", 3).type(SceneType.LOCATION).build()));

        WritingRemark r = remark("WRITE-011-ISOLATED-SCENE");
        assertEquals("lost", r.entityId());
    }

    @Test
    void isolatedScene_notRaised_forAnOpeningOrAProactiveScene_orWithoutLinks() {
        // « event » n'a pas de lien entrant mais en a un sortant : scène que le MJ déclenche.
        tree(List.of(
                scene("s1", 0).branches(List.of(to("s2"))).build(),
                scene("s2", 1).type(SceneType.LOCATION).build(),
                scene("event", 2).type(SceneType.EVENT).branches(List.of(to("s2"))).build()));
        assertFalse(ruleIds().contains("WRITE-011-ISOLATED-SCENE"));
    }

    @Test
    void isolatedScene_notRaised_whenTheChapterDoesNotUseLinks() {
        tree(List.of(scene("s1", 0).branches(List.of(to("s2"))).build(),
                scene("s2", 1).type(SceneType.LOCATION).build(),
                scene("s3", 2).build()));
        assertFalse(ruleIds().contains("WRITE-011-ISOLATED-SCENE"), "une seule scène reliée : pas un graphe");
    }

    // --- WRITE-012 : passage obligé ---

    @Test
    void chokepoint_everyPathGoesThroughOneScene() {
        // s1 → (a | b) → gate → (end1 | end2)
        tree(List.of(
                scene("s1", 0).branches(List.of(to("a"), to("b"))).build(),
                scene("a", 1).type(SceneType.LOCATION).branches(List.of(to("gate"))).build(),
                scene("b", 2).branches(List.of(to("gate"))).build(),
                scene("gate", 3).type(SceneType.LOCATION).branches(List.of(to("end1"), to("end2"))).build(),
                scene("end1", 4).build(),
                scene("end2", 5).type(SceneType.EVENT).build()));

        WritingRemark r = remark("WRITE-012-CHOKEPOINT");
        assertEquals("gate", r.entityId());
        assertEquals("1", r.params().get("count"));
    }

    @Test
    void chokepoint_notRaised_whenAnotherRouteExists() {
        // s1 → a → end ; s1 → b → end : deux routes indépendantes.
        tree(List.of(
                scene("s1", 0).branches(List.of(to("a"), to("b"))).build(),
                scene("a", 1).type(SceneType.LOCATION).branches(List.of(to("end"))).build(),
                scene("b", 2).branches(List.of(to("end"))).build(),
                scene("end", 3).type(SceneType.EVENT).build()));
        assertFalse(ruleIds().contains("WRITE-012-CHOKEPOINT"));
    }

    // --- WRITE-013 : donjon en couloir ---

    private static Room room(String id, String... targets) {
        List<RoomBranch> branches = new ArrayList<>();
        for (String t : targets) branches.add(RoomBranch.of("porte", t));
        return Room.builder().id(id).name(id).order(0).branches(branches).build();
    }

    @Test
    void linearDungeon_roomsLinkedWithoutAnyLoop() {
        tree(List.of(scene("crypt", 0).type(SceneType.LOCATION).rooms(List.of(
                room("r1", "r2"), room("r2", "r1", "r3"), room("r3", "r4"), room("r4"))).build()));

        WritingRemark r = remark("WRITE-013-LINEAR-DUNGEON");
        assertEquals("4", r.params().get("rooms"));
    }

    @Test
    void linearDungeon_notRaised_withALoop_orUnlinkedRooms() {
        tree(List.of(
                scene("loop", 0).type(SceneType.LOCATION).rooms(List.of(
                        room("r1", "r2"), room("r2", "r3"), room("r3", "r4"), room("r4", "r1"))).build(),
                scene("plain", 1).rooms(List.of(room("x1"), room("x2"), room("x3"), room("x4"))).build()));
        assertFalse(ruleIds().contains("WRITE-013-LINEAR-DUNGEON"));
    }

    // --- WRITE-014 : enquête sans relance ---

    @Test
    void noProactive_investigationWithoutAnyEvent() {
        tree(List.of(
                scene("s1", 0).branches(List.of(to("s2"), to("rev"))).build(),
                scene("s2", 1).type(SceneType.LOCATION).branches(List.of(to("rev"))).build(),
                scene("rev", 2).type(SceneType.REVELATION).build()));
        assertEquals(ReadinessEntityType.CHAPTER, remark("WRITE-014-NO-PROACTIVE").entityType());
    }

    @Test
    void noProactive_notRaised_withAnEventScene() {
        tree(List.of(
                scene("s1", 0).branches(List.of(to("s2"), to("rev"))).build(),
                scene("s2", 1).type(SceneType.EVENT).branches(List.of(to("rev"))).build(),
                scene("rev", 2).type(SceneType.REVELATION).build()));
        assertFalse(ruleIds().contains("WRITE-014-NO-PROACTIVE"));
    }

    // --- WRITE-015 : indices tous du même genre ---

    @Test
    void sameSourceClues_threePathsAllFromNpcScenes() {
        tree(List.of(
                scene("n1", 0).branches(List.of(to("rev"))).build(),
                scene("n2", 1).branches(List.of(to("rev"))).build(),
                scene("n3", 2).branches(List.of(to("rev"))).build(),
                scene("rev", 3).type(SceneType.REVELATION).build()));

        WritingRemark r = remark("WRITE-015-SAME-SOURCE-CLUES");
        assertEquals("NPC", r.params().get("kind"));
        assertEquals("3", r.params().get("count"));
        assertFalse(ruleIds().contains("WRITE-003-SINGLE-CLUE"));
    }

    // --- WRITE-008 : la tactique des adversaires donne un but au combat ---

    @Test
    void combatPurpose_notRaised_whenTacticsAreWritten() {
        tree(List.of(scene("fight", 0).type(SceneType.ENCOUNTER).choicesConsequences(null)
                .tactics("Ils fuient dès que leur chef tombe").build()));
        assertFalse(ruleIds().contains("WRITE-008-COMBAT-NO-PURPOSE"));
    }

    // --- WRITE-016 : opposant ou allié sans motivation ---

    @Test
    void npcWithoutMotivation_onlyForPlotDrivingRoles() {
        when(npcRepository.findByCampaignId(CAMP)).thenReturn(List.of(
                Npc.builder().id("n1").name("Ysolde").story(new NpcStory("OPPONENT", " ", null, null)).build(),
                Npc.builder().id("n2").name("Borin").story(new NpcStory("ALLY", "Protéger sa fille", null, null)).build(),
                Npc.builder().id("n3").name("Le passant").story(new NpcStory("EXTRA", null, null, null)).build(),
                Npc.builder().id("n4").name("Sans fiche").build()));

        List<WritingRemark> remarks = service.review(CAMP).remarks().stream()
                .filter(r -> r.ruleId().equals("WRITE-016-NPC-NO-MOTIVATION")).toList();
        assertEquals(1, remarks.size());
        assertEquals("n1", remarks.get(0).entityId());
        assertEquals(ReadinessEntityType.NPC, remarks.get(0).entityType());
        assertEquals("OPPONENT", remarks.get(0).params().get("role"));
    }

    // --- WRITE-017 : une seule accroche ---

    @Test
    void singleHook_whenTheArcHasExactlyOne() {
        Arc arc = arc("arc", ArcType.HUB);
        arc.setHooks("- Le prêtre a disparu");
        tree(arc, chapter("chap", "arc"), List.of(scene("s1", 0).build()));
        assertEquals(ReadinessEntityType.ARC, remark("WRITE-017-SINGLE-HOOK").entityType());
    }

    @Test
    void singleHook_notRaised_withSeveralHooks_orNone() {
        Arc several = arc("arc", ArcType.HUB);
        several.setHooks("- Le prêtre a disparu\n\n- Une récompense est offerte");
        tree(several, chapter("chap", "arc"), List.of(scene("s1", 0).build()));
        assertFalse(ruleIds().contains("WRITE-017-SINGLE-HOOK"));

        Arc none = arc("arc", ArcType.HUB);
        tree(none, chapter("chap", "arc"), List.of(scene("s1", 0).build()));
        assertFalse(ruleIds().contains("WRITE-017-SINGLE-HOOK"), "accroches non renseignées : pas de remarque");
    }

    // --- WRITE-018 à 021 : méthode guidée du chapitre ---

    private static Chapter guidedChapter(String method) {
        Chapter c = chapter("chap", "arc");
        c.setGuidedMethod(method);
        return c;
    }

    /** Les scènes d'une méthode, une par rôle, dans l'ordre (typées, avec un choix décrit). */
    private static List<Scene.SceneBuilder> roleScenes(String... roles) {
        return IntStream.range(0, roles.length)
                .mapToObj(i -> scene(roles[i], i).guidedRole(roles[i]))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private static List<Scene> built(List<Scene.SceneBuilder> builders) {
        return builders.stream().map(Scene.SceneBuilder::build).toList();
    }

    @Test
    void methodIncomplete_whenARoleHasNoScene() {
        List<Scene.SceneBuilder> rooms = roleScenes("room1", "room2", "room4");
        tree(arc("arc", ArcType.LINEAR), guidedChapter("five-room"), built(rooms));
        WritingRemark r = remark("WRITE-018-METHOD-INCOMPLETE");
        assertEquals(ReadinessEntityType.CHAPTER, r.entityType());
        assertEquals("2", r.params().get("count"));
        assertEquals("5", r.params().get("total"));
    }

    @Test
    void methodIncomplete_notRaised_whenEveryRoleIsHeld_orWithoutMethod_orUnknownMethod() {
        List<Scene> rooms = built(roleScenes("room1", "room2", "room3", "room4", "room5"));
        tree(arc("arc", ArcType.LINEAR), guidedChapter("five-room"), rooms);
        assertFalse(ruleIds().contains("WRITE-018-METHOD-INCOMPLETE"));

        tree(arc("arc", ArcType.LINEAR), guidedChapter(null), built(roleScenes("room1")));
        assertFalse(ruleIds().contains("WRITE-018-METHOD-INCOMPLETE"));

        tree(arc("arc", ArcType.LINEAR), guidedChapter("heist"), built(roleScenes("plan")));
        assertFalse(ruleIds().contains("WRITE-018-METHOD-INCOMPLETE"));
    }

    @Test
    void trialIsCombat_whenTheSecondRoomIsAFight() {
        List<Scene.SceneBuilder> rooms = roleScenes("room1", "room2", "room3", "room4", "room5");
        rooms.get(1).type(SceneType.ENCOUNTER).gmSecretNotes("Ils gardent le pont");
        tree(arc("arc", ArcType.LINEAR), guidedChapter("five-room"), built(rooms));
        assertEquals("room2", remark("WRITE-019-TRIAL-IS-COMBAT").entityId());
    }

    @Test
    void trialIsCombat_notRaised_whenAnotherRoomIsAFight() {
        List<Scene.SceneBuilder> rooms = roleScenes("room1", "room2", "room3", "room4", "room5");
        rooms.get(3).type(SceneType.ENCOUNTER).gmSecretNotes("Il défend son trésor");
        tree(arc("arc", ArcType.LINEAR), guidedChapter("five-room"), built(rooms));
        assertFalse(ruleIds().contains("WRITE-019-TRIAL-IS-COMBAT"));
    }

    @Test
    void conclusionFewClues_whenFewerThanThreeLeadsReachIt() {
        List<Scene.SceneBuilder> nodes = roleScenes("hook", "node1", "node2", "node3", "conclusion", "proactive");
        nodes.get(1).branches(List.of(to("conclusion")));
        nodes.get(2).branches(List.of(to("conclusion")));
        nodes.get(4).type(SceneType.ENCOUNTER).gmSecretNotes("Le coupable se défend");
        tree(arc("arc", ArcType.LINEAR), guidedChapter("investigation"), built(nodes));
        WritingRemark r = remark("WRITE-020-CONCLUSION-FEW-CLUES");
        assertEquals("conclusion", r.entityId());
        assertEquals("2", r.params().get("incoming"));
    }

    @Test
    void conclusionFewClues_notRaised_withThreeLeads_orWhenTheRevelationRuleAlreadySpeaks() {
        List<Scene.SceneBuilder> nodes = roleScenes("hook", "node1", "node2", "node3", "conclusion", "proactive");
        nodes.get(1).branches(List.of(to("conclusion")));
        nodes.get(2).branches(List.of(to("conclusion")));
        nodes.get(3).branches(List.of(to("conclusion")));
        nodes.get(4).type(SceneType.ENCOUNTER).gmSecretNotes("Le coupable se défend");
        tree(arc("arc", ArcType.LINEAR), guidedChapter("investigation"), built(nodes));
        assertFalse(ruleIds().contains("WRITE-020-CONCLUSION-FEW-CLUES"));

        List<Scene.SceneBuilder> revelation = roleScenes("hook", "node1", "node2", "node3", "conclusion", "proactive");
        revelation.get(1).branches(List.of(to("conclusion")));
        revelation.get(2).branches(List.of(to("node3")));
        revelation.get(4).type(SceneType.REVELATION);
        tree(arc("arc", ArcType.LINEAR), guidedChapter("investigation"), built(revelation));
        Set<String> ids = ruleIds();
        assertTrue(ids.contains("WRITE-003-SINGLE-CLUE"));
        assertFalse(ids.contains("WRITE-020-CONCLUSION-FEW-CLUES"));
    }

    @Test
    void planWithoutSigns_whenMostStepsShowNothingToThePlayers() {
        List<Scene.SceneBuilder> steps = roleScenes("step1", "step2", "step3", "step4", "step5", "step6");
        for (int i = 0; i < 4; i++) steps.get(i).choicesConsequences(null);
        tree(arc("arc", ArcType.LINEAR), guidedChapter("villain-plan"), built(steps));
        WritingRemark r = remark("WRITE-021-PLAN-WITHOUT-SIGNS");
        assertEquals("4", r.params().get("count"));
        assertEquals("6", r.params().get("total"));
    }

    @Test
    void planWithoutSigns_notRaised_whenMostStepsLeaveASign() {
        List<Scene.SceneBuilder> steps = roleScenes("step1", "step2", "step3", "step4", "step5", "step6");
        steps.get(0).choicesConsequences(null);
        tree(arc("arc", ArcType.LINEAR), guidedChapter("villain-plan"), built(steps));
        assertFalse(ruleIds().contains("WRITE-021-PLAN-WITHOUT-SIGNS"));
    }

    /** Un donjon en 5 salles tel que l'assistant le crée : salles chaînées, récompense en révélation. */
    private static List<Scene> chainedFiveRooms() {
        List<Scene.SceneBuilder> rooms = roleScenes("room1", "room2", "room3", "room4", "room5");
        for (int i = 0; i < 4; i++) rooms.get(i).branches(List.of(to("room" + (i + 2))));
        rooms.get(4).type(SceneType.REVELATION);
        return built(rooms);
    }

    @Test
    void fiveRoomDungeon_isNotBlamedForBeingLinear() {
        tree(arc("arc", ArcType.HUB), guidedChapter("five-room"), chainedFiveRooms());
        Set<String> ids = ruleIds();
        assertFalse(ids.contains("WRITE-012-CHOKEPOINT"));
        assertFalse(ids.contains("WRITE-003-SINGLE-CLUE"));
    }

    @Test
    void sameChainWithoutTheMethod_isStillReviewed() {
        tree(arc("arc", ArcType.HUB), guidedChapter(null), chainedFiveRooms());
        Set<String> ids = ruleIds();
        assertTrue(ids.contains("WRITE-012-CHOKEPOINT"));
        assertTrue(ids.contains("WRITE-003-SINGLE-CLUE"));
    }

    @Test
    void remarksOfAGuidedChapter_carryItsMethod() {
        tree(arc("arc", ArcType.LINEAR), guidedChapter("five-room"), built(roleScenes("room1", "room2", "room4")));
        assertEquals("five-room", remark("WRITE-018-METHOD-INCOMPLETE").params().get("guidedMethod"));
    }

    // --- Conteneur de quête : les enjeux écrits sur la quête comptent ---

    private static Quest questOver(String chapterId, String stakes) {
        return Quest.builder().id("q1").campaignId(CAMP).arcId("arc").name("Quête").narrativeStakes(stakes)
                .nodes(List.of(new com.loremind.domain.campaigncontext.quest.QuestNodeRef(
                        com.loremind.domain.campaigncontext.quest.NodeType.CHAPTER, chapterId, 0)))
                .build();
    }

    @Test
    void noStakes_notRaised_onAQuestContainerWhoseQuestHasStakes() {
        Chapter container = chapter("chap", "arc");
        container.setNarrativeStakes(null);
        tree(arc("arc", ArcType.HUB), container, List.of(scene("s1", 0).build()));
        when(questRepository.findByCampaignId(CAMP)).thenReturn(List.of(questOver("chap", "La lignée s'éteint")));
        assertFalse(ruleIds().contains("WRITE-005-NO-STAKES"));
    }

    @Test
    void noStakes_stillRaised_whenTheQuestHasNoneEither() {
        Chapter container = chapter("chap", "arc");
        container.setNarrativeStakes(null);
        tree(arc("arc", ArcType.HUB), container, List.of(scene("s1", 0).build()));
        when(questRepository.findByCampaignId(CAMP)).thenReturn(List.of(questOver("chap", " ")));
        assertTrue(ruleIds().contains("WRITE-005-NO-STAKES"));
    }

    // --- Arc créé d'office : ni réclamé, ni cité ---

    private static Arc defaultArc(String name) {
        return Arc.builder().id("arc").name(name).campaignId(CAMP).type(ArcType.LINEAR).order(0).build();
    }

    @Test
    void implicitArc_isNotAskedForStakes_andTheEndingRemarkDoesNotNameIt() {
        tree(defaultArc("Arc principal"), chapter("chap", "arc"), List.of(
                scene("s1", 0).build(),
                scene("final", 1).type(SceneType.LOCATION).choicesConsequences(null).build()));

        assertTrue(service.review(CAMP).remarks().stream().noneMatch(r -> r.entityType() == ReadinessEntityType.ARC));
        assertEquals("true", remark("WRITE-009-SINGLE-ENDING").params().get("implicitArc"));
    }

    @Test
    void arcNamedByTheAuthor_isReviewedAsBefore() {
        tree(defaultArc("La saison des cendres"), chapter("chap", "arc"), List.of(
                scene("s1", 0).build(),
                scene("final", 1).type(SceneType.LOCATION).choicesConsequences(null).build()));

        assertEquals(ReadinessEntityType.ARC, remark("WRITE-005-NO-STAKES").entityType());
        assertNull(remark("WRITE-009-SINGLE-ENDING").params().get("implicitArc"));
    }

    @Test
    void implicitArc_requiresALoneBareLinearArcWithItsDefaultName() {
        Arc lone = defaultArc("Main arc");
        Arc system = Arc.builder().id("sys").name("Quêtes libres").campaignId(CAMP).type(ArcType.SYSTEM).order(9999).build();
        assertTrue(ImplicitArc.is(lone, List.of(lone)));
        assertTrue(ImplicitArc.is(lone, List.of(lone, system)));

        Arc other = Arc.builder().id("a2").name("Acte II").campaignId(CAMP).type(ArcType.LINEAR).order(1).build();
        assertFalse(ImplicitArc.is(lone, List.of(lone, other)));
        assertFalse(ImplicitArc.is(defaultArc("Acte I"), List.of(defaultArc("Acte I"))));

        Arc written = defaultArc("Arc principal");
        written.setHooks("- Un ami disparaît");
        assertFalse(ImplicitArc.is(written, List.of(written)));

        Arc hub = Arc.builder().id("hub").name("Arc principal").campaignId(CAMP).type(ArcType.HUB).order(0).build();
        assertFalse(ImplicitArc.is(hub, List.of(hub)));
    }
}
