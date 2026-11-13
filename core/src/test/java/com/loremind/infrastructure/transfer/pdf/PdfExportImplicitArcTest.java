package com.loremind.infrastructure.transfer.pdf;

import com.loremind.infrastructure.persistence.entity.*;
import com.loremind.infrastructure.persistence.jpa.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Arc créé d'office dans le livret : le seul arc de la campagne, vide de texte et encore
 * nommé « Arc principal », n'est pas imprimé comme un arc — ses chapitres suivent directement
 * la partie. Un arc que l'auteur a nommé ou écrit garde son titre (campagnes existantes).
 */
@SpringBootTest
@Transactional
class PdfExportImplicitArcTest {

    @Autowired private PdfExportService service;
    @Autowired private CampaignJpaRepository campaignRepo;
    @Autowired private ArcJpaRepository arcRepo;
    @Autowired private ChapterJpaRepository chapterRepo;
    @Autowired private SceneJpaRepository sceneRepo;

    /** Une campagne d'un seul arc et de deux chapitres écrits (donc hors mode plat). */
    private String campaign(String arcName, String arcStakes) {
        CampaignJpaEntity camp = campaignRepo.save(CampaignJpaEntity.builder().name("C").arcsCount(1).build());
        ArcJpaEntity arc = arcRepo.save(ArcJpaEntity.builder().name(arcName).stakes(arcStakes)
                .campaignId(camp.getId()).order(0).build());
        for (String name : new String[]{"La crypte oubliée", "Le phare éteint"}) {
            ChapterJpaEntity ch = chapterRepo.save(ChapterJpaEntity.builder().name(name)
                    .arcId(arc.getId()).order(0).narrativeStakes("Le village sera maudit.").build());
            sceneRepo.save(SceneJpaEntity.builder().name("L'entrée").chapterId(ch.getId()).order(0).build());
        }
        return String.valueOf(camp.getId());
    }

    @Test
    void defaultArc_isNotPrinted_itsChaptersFollowThePartDirectly() {
        String x = service.xhtml(campaign("Arc principal", null), PdfExportOptions.defaults());

        assertTrue(x.contains("id=\"part-narrative\">Structure narrative</h1>"));
        assertFalse(x.contains("Arc principal"), "le nom de l'arc créé d'office n'apparaît nulle part");
        assertFalse(x.contains("class=\"arc-head\""), "pas de titre d'arc");
        assertTrue(x.contains("La crypte oubliée"));
        assertTrue(x.contains("Le phare éteint"));
    }

    @Test
    void defaultArc_inEnglish_isNotPrintedEither() {
        String x = service.xhtml(campaign("Main arc", null), PdfExportOptions.defaults());
        assertFalse(x.contains("Main arc"));
        assertFalse(x.contains("class=\"arc-head\""));
    }

    @Test
    void arcNamedByTheAuthor_keepsItsTitle() {
        String x = service.xhtml(campaign("La saison des cendres", null), PdfExportOptions.defaults());
        assertTrue(x.contains("class=\"arc-head\""));
        assertTrue(x.contains("La saison des cendres"));
    }

    @Test
    void defaultArcWithWrittenContent_keepsItsTitle() {
        String x = service.xhtml(campaign("Arc principal", "La vallée brûle."), PdfExportOptions.defaults());
        assertTrue(x.contains("class=\"arc-head\""));
        assertTrue(x.contains("Arc principal"));
        assertTrue(x.contains("La vallée brûle."));
    }

    @Test
    void defaultArc_isNotPrintedInTheParchmentThemeEither() {
        PdfExportOptions parchment = PdfExportOptions.parse(null, null, null, null, null, "parchment");
        String x = service.xhtml(campaign("Arc principal", null), parchment);

        assertFalse(x.contains("Arc principal"));
        assertFalse(x.contains("class=\"arc-head\""));
        assertTrue(x.contains("La crypte oubliée"));
        assertTrue(x.contains("Le phare éteint"));
    }

    @Test
    void adventureOutline_listsTheChaptersWithoutNamingTheDefaultArc() {
        String id = campaign("Arc principal", null);
        CampaignJpaEntity camp = campaignRepo.findById(Long.valueOf(id)).orElseThrow();
        camp.setPublication(new com.loremind.domain.campaigncontext.CampaignPublication(
                null, null, null, null, null, null, "Une tour se rallume.", null, null, null, null, null, null, null));
        campaignRepo.save(camp);

        String x = service.xhtml(id, PdfExportOptions.defaults());

        assertTrue(x.contains("Structure de l'aventure"), "le plan de l'aventure est imprimé");
        assertFalse(x.contains("Arc principal"), "le plan ne nomme pas l'arc créé d'office");
        int outline = x.indexOf("Structure de l'aventure");
        int narrative = x.indexOf("id=\"part-narrative\"");
        assertTrue(outline < narrative);
        String plan = x.substring(outline, narrative);
        assertTrue(plan.contains("La crypte oubliée") && plan.contains("Le phare éteint"),
                "le plan liste les chapitres");
    }

    @Test
    void implicitArcRule_needsALoneNonHubBareArcWithItsDefaultName() {
        ArcJpaEntity lone = ArcJpaEntity.builder().name("Arc principal").build();
        ArcJpaEntity other = ArcJpaEntity.builder().name("Acte II").build();
        assertTrue(PdfExportService.isImplicitArc(java.util.List.of(lone)));
        assertFalse(PdfExportService.isImplicitArc(java.util.List.of(lone, other)));
        assertFalse(PdfExportService.isImplicitArc(java.util.List.of(other)));
        assertFalse(PdfExportService.isImplicitArc(java.util.List.of()));
    }
}
