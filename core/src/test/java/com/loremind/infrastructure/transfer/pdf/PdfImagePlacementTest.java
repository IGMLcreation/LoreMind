package com.loremind.infrastructure.transfer.pdf;

import com.loremind.domain.files.ports.FileStorage;
import com.loremind.domain.images.ports.ImageStorage;
import com.loremind.infrastructure.persistence.entity.ArcJpaEntity;
import com.loremind.infrastructure.persistence.entity.CampaignJpaEntity;
import com.loremind.infrastructure.persistence.entity.ChapterJpaEntity;
import com.loremind.infrastructure.persistence.entity.ImageJpaEntity;
import com.loremind.infrastructure.persistence.jpa.CampaignJpaRepository;
import com.loremind.infrastructure.persistence.jpa.EnemyJpaRepository;
import com.loremind.infrastructure.persistence.jpa.GameSystemJpaRepository;
import com.loremind.infrastructure.persistence.jpa.ImageJpaRepository;
import com.loremind.infrastructure.persistence.jpa.LoreNodeJpaRepository;
import com.loremind.infrastructure.persistence.jpa.NpcJpaRepository;
import com.loremind.infrastructure.persistence.jpa.PageJpaRepository;
import com.loremind.infrastructure.persistence.jpa.RandomTableJpaRepository;
import com.loremind.infrastructure.persistence.jpa.StoredFileJpaRepository;
import com.loremind.infrastructure.persistence.jpa.TemplateJpaRepository;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Le placement choisi par l'auteur pour une illustration (champ {@code illustrationPlacements}
 * d'un arc, d'un chapitre, d'une scène ou d'une quête) pilote le livret Parchemin, et lui seul.
 * Campagne d'essai : un arc (image 7, en hauteur), un chapitre (image 8, en paysage) et, dans
 * certains tests, une scène (image 9, en paysage).
 */
class PdfImagePlacementTest {

    private static final String PLATE = "<div class=\"plate\">";
    private static final String ARC_HEAD = "id=\"arc-2\"";
    private static final String CHAPTER_HEAD = "id=\"ch-3\"";

    private static PdfExportService service(Map<String, String> arcPlacements, Map<String, String> chapterPlacements)
            throws IOException {
        return service(arcPlacements, chapterPlacements, null);
    }

    /** @param scenePlacements placements de l'image de la scène ; null = pas de scène dans le chapitre */
    private static PdfExportService service(Map<String, String> arcPlacements, Map<String, String> chapterPlacements,
                                            Map<String, String> scenePlacements) throws IOException {
        var campaign = CampaignJpaEntity.builder().id(1L).name("Essai").build();
        var campaigns = mock(CampaignJpaRepository.class);
        when(campaigns.findById(1L)).thenReturn(Optional.of(campaign));
        var st = new Structure();
        st.visibleArcs = List.of(ArcJpaEntity.builder().id(2L).name("Arc").description("Le texte de l'arc.")
                .illustrationImageIds(List.of("7")).illustrationPlacements(arcPlacements).build());
        st.chaptersByArc.put(2L, List.of(ChapterJpaEntity.builder().id(3L).name("Chapitre")
                .description("Le texte du chapitre.").illustrationImageIds(List.of("8"))
                .illustrationPlacements(chapterPlacements).build()));
        st.scenesByChapter.put(3L, scenePlacements == null ? List.of() : List.of(
                com.loremind.infrastructure.persistence.entity.SceneJpaEntity.builder().id(4L).chapterId(3L).name("Scène")
                        .atmosphere("Une ambiance.").illustrationImageIds(List.of("9"))
                        .illustrationPlacements(scenePlacements).build()));
        var loader = mock(PdfStructureLoader.class);
        when(loader.load(campaign)).thenReturn(st);

        var images = mock(ImageJpaRepository.class);
        var storage = mock(ImageStorage.class);
        image(images, storage, 7L, 600, 840);   // en hauteur, proche du format de la page
        image(images, storage, 8L, 900, 500);   // en paysage
        image(images, storage, 9L, 800, 500);   // en paysage (scène)
        var encoder = new PdfImageEncoder(images, mock(StoredFileJpaRepository.class), storage, mock(FileStorage.class));
        return new PdfExportService(campaigns, mock(NpcJpaRepository.class), mock(EnemyJpaRepository.class),
                mock(RandomTableJpaRepository.class), mock(GameSystemJpaRepository.class),
                mock(LoreNodeJpaRepository.class), mock(PageJpaRepository.class), mock(TemplateJpaRepository.class),
                loader, encoder);
    }

    private static void image(ImageJpaRepository images, ImageStorage storage, long id, int width, int height)
            throws IOException {
        when(images.findById(id)).thenReturn(Optional.of(
                ImageJpaEntity.builder().id(id).storageKey("k" + id).contentType("image/png").build()));
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", png);
        when(storage.download("k" + id)).thenAnswer(inv -> new ByteArrayInputStream(png.toByteArray()));
    }

    private static String parchment(Map<String, String> arc, Map<String, String> chapter, boolean print) throws IOException {
        return service(arc, chapter).xhtml("1", PdfExportOptions.parse("gm", "A4", print, null, null, "parchment"));
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) n++;
        return n;
    }

    @Test
    void automatic_keepsTheThemeRules_plateForATallArcImage_bannerForTheChapter() throws IOException {
        String x = parchment(Map.of(), Map.of(), false);
        assertEquals(1, count(x, PLATE));
        assertTrue(x.indexOf(PLATE) < x.indexOf(ARC_HEAD));
        int banner = x.indexOf("<div class=\"opener");
        assertTrue(banner > x.indexOf(ARC_HEAD) && banner < x.indexOf(CHAPTER_HEAD));
        assertFalse(x.contains("id=\"fade-"));
    }

    @Test
    void banner_isUsedEvenForATallArcImage() throws IOException {
        String x = parchment(Map.of("7", "BANNER"), Map.of(), false);
        assertFalse(x.contains(PLATE), "pas de planche : l'auteur a demandé un bandeau");
        assertTrue(x.indexOf("<div class=\"opener") < x.indexOf(ARC_HEAD));
    }

    @Test
    void inText_neverOpens_theImageStaysInTheText() throws IOException {
        String x = parchment(Map.of("7", "IN_TEXT"), Map.of("8", "IN_TEXT"), false);
        assertFalse(x.contains(PLATE));
        assertFalse(x.contains("<div class=\"opener"));
        // Les deux images sont dans le texte, chacune après son titre.
        int arcFigure = x.indexOf("<div class=\"illus\">", x.indexOf(ARC_HEAD));
        int chapterFigure = x.indexOf("<div class=\"illus\">", x.indexOf(CHAPTER_HEAD));
        assertTrue(arcFigure > 0 && arcFigure < x.indexOf(CHAPTER_HEAD));
        assertTrue(chapterFigure > x.indexOf(CHAPTER_HEAD));
        assertEquals(2, count(x, "<div class=\"illus\">"));
    }

    @Test
    void fullPage_givesAChapterItsOwnPlate_evenForALandscapeImage() throws IOException {
        String x = parchment(Map.of(), Map.of("8", "FULL_PAGE"), false);
        assertEquals(2, count(x, PLATE), "planche de l'arc (automatique) et planche du chapitre (demandée)");
        int chapterPlate = x.lastIndexOf(PLATE);
        assertTrue(chapterPlate > x.indexOf(ARC_HEAD) && chapterPlate < x.indexOf(CHAPTER_HEAD));
        // L'image en paysage est recadrée au format de la page avant d'être posée.
        assertTrue(x.substring(chapterPlate).startsWith(PLATE + "<img style=\"width:21.00cm;height:29.67cm\""));
    }

    @Test
    void fadedPlacements_reserveTheirSlots() throws IOException {
        String x = parchment(Map.of("7", "FADE_TOP"), Map.of("8", "FADE_BOTTOM"), false);
        assertFalse(x.contains(PLATE));
        assertFalse(x.contains("<div class=\"opener"));
        assertTrue(x.indexOf("class=\"fade-slot fade-top") < x.indexOf(ARC_HEAD));
        int mark = x.indexOf("class=\"fade-mark\"");
        assertTrue(mark > x.indexOf(CHAPTER_HEAD) && mark < x.indexOf("class=\"fade-slot fade-bottom\""));
        assertFalse(x.contains("<div class=\"illus\">"), "aucune des deux images ne reste dans le texte");
    }

    @Test
    void printMode_neverBleeds_whateverThePlacement() throws IOException {
        String x = parchment(Map.of("7", "FULL_PAGE"), Map.of("8", "FADE_TOP"), true);
        assertFalse(x.contains(PLATE));
        assertFalse(x.contains("id=\"fade-"));
        assertEquals(2, count(x, "<div class=\"opener"), "deux bandeaux bornés à la place");
        String fadeBottom = parchment(Map.of(), Map.of("8", "FADE_BOTTOM"), true);
        assertFalse(fadeBottom.contains("id=\"fade-"));
        assertEquals(1, count(fadeBottom, "<div class=\"illus\">"), "l'image du chapitre reste une image ordinaire");
    }

    @Test
    void classicTheme_ignoresPlacements() throws IOException {
        PdfExportOptions classic = PdfExportOptions.defaults();
        String plain = service(Map.of(), Map.of()).xhtml("1", classic);
        String placed = service(Map.of("7", "FADE_TOP"), Map.of("8", "FULL_PAGE")).xhtml("1", classic);
        assertEquals(plain, placed);
        assertEquals(plain, service(Map.of("7", "IN_TEXT"), Map.of("8", "FADE_BOTTOM")).xhtml("1", classic));
    }

    @Test
    void scene_followsItsPlacement_andAutomaticKeepsTheImageInTheText() throws IOException {
        String sceneHead = "id=\"scene-4\"";
        PdfExportOptions parchment = PdfExportOptions.parse("gm", "A4", false, null, null, "parchment");

        // Automatique et « dans le texte » : l'image reste dans la scène, encadrée.
        for (Map<String, String> placement : List.of(Map.<String, String>of(), Map.of("9", "IN_TEXT"))) {
            String x = service(Map.of("7", "IN_TEXT"), Map.of("8", "IN_TEXT"), placement).xhtml("1", parchment);
            assertTrue(x.indexOf("<div class=\"illus\">", x.indexOf(sceneHead)) > 0, placement.toString());
            assertFalse(x.contains("<div class=\"opener"));
        }

        // Bandeau : hors colonnes, donc hors de l'arc et du chapitre, qui reprennent autour de la scène.
        String banner = service(Map.of("7", "IN_TEXT"), Map.of("8", "IN_TEXT"), Map.of("9", "BANNER")).xhtml("1", parchment);
        int opener = banner.indexOf("<div class=\"opener");
        assertTrue(opener > banner.indexOf(CHAPTER_HEAD) && opener < banner.indexOf(sceneHead));
        assertTrue(banner.substring(opener, banner.indexOf(sceneHead))
                .endsWith("<div class=\"editorial-flow\"><div class=\"arc\"><div class=\"chapter\"><div class=\"scene\"><div class=\"scene-head\" "));
        assertEquals(2, count(banner, "<div class=\"illus\">"), "seules les images de l'arc et du chapitre restent dans le texte");

        // Pleine page et fondues : planche avant la scène, emplacements réservés.
        String plate = service(Map.of("7", "IN_TEXT"), Map.of("8", "IN_TEXT"), Map.of("9", "FULL_PAGE")).xhtml("1", parchment);
        assertEquals(1, count(plate, PLATE));
        assertTrue(plate.indexOf(PLATE) > plate.indexOf(CHAPTER_HEAD) && plate.indexOf(PLATE) < plate.indexOf(sceneHead));
        String fadeTop = service(Map.of("7", "IN_TEXT"), Map.of("8", "IN_TEXT"), Map.of("9", "FADE_TOP")).xhtml("1", parchment);
        assertTrue(fadeTop.indexOf("class=\"fade-slot fade-top") < fadeTop.indexOf(sceneHead));
        String fadeBottom = service(Map.of("7", "IN_TEXT"), Map.of("8", "IN_TEXT"), Map.of("9", "FADE_BOTTOM")).xhtml("1", parchment);
        int mark = fadeBottom.indexOf("class=\"fade-mark\"");
        assertTrue(mark > fadeBottom.indexOf(sceneHead) && mark < fadeBottom.indexOf("class=\"fade-slot fade-bottom\""));

        // Le document reste bien formé et se rend, quel que soit le placement de la scène.
        for (String placement : List.of("BANNER", "FULL_PAGE", "FADE_TOP", "FADE_BOTTOM", "IN_TEXT")) {
            byte[] pdf = service(Map.of(), Map.of(), Map.of("9", placement)).export("1", parchment);
            assertEquals("%PDF-", new String(pdf, 0, 5, java.nio.charset.StandardCharsets.US_ASCII), placement);
        }

        // Thème classique : le placement de la scène ne change rien.
        PdfExportOptions classic = PdfExportOptions.defaults();
        assertEquals(service(Map.of(), Map.of(), Map.of()).xhtml("1", classic),
                service(Map.of(), Map.of(), Map.of("9", "FADE_BOTTOM")).xhtml("1", classic));
    }

    @Test
    void unknownPlacement_isTreatedAsAutomatic() throws IOException {
        assertEquals(parchment(Map.of(), Map.of(), false), parchment(Map.of("7", "SIDEBAR"), Map.of("9", "BANNER"), false));
    }
}
