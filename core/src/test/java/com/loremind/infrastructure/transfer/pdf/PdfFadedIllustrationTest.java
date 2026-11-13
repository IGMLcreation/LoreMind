package com.loremind.infrastructure.transfer.pdf;

import com.loremind.domain.files.ports.FileStorage;
import com.loremind.domain.images.ports.ImageStorage;
import com.loremind.infrastructure.persistence.jpa.ImageJpaRepository;
import com.loremind.infrastructure.persistence.jpa.StoredFileJpaRepository;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * ESSAI « illustrations fondues » (theme Parchemin) : image dessinee apres la pagination, bord
 * irregulier calcule. Les placements sont simules par le livret de demonstration
 * ({@link PdfExportPreviewTest#demoService(boolean)}) : le modele n'a pas de champ pour cela.
 */
class PdfFadedIllustrationTest {

    private static final float CM = 72f / 2.54f;
    private static PdfExportService faded;

    @BeforeAll
    static void demo() throws Exception {
        faded = PdfExportPreviewTest.demoService(true);
    }

    private static PdfExportOptions options(String format, boolean print, String theme) {
        return PdfExportOptions.parse("gm", format, print, null, null, theme);
    }

    /** Pages (a partir de 1) qui portent une image a masque de transparence. */
    private static List<Integer> fadedPages(byte[] pdfBytes) throws IOException {
        List<Integer> pages = new ArrayList<>();
        try (PDDocument pdf = PDDocument.load(pdfBytes)) {
            for (int i = 0; i < pdf.getNumberOfPages(); i++) {
                PDPage page = pdf.getPage(i);
                PDResources resources = page.getResources();
                if (resources == null) continue;
                Set<COSBase> masked = new HashSet<>();
                for (COSName name : resources.getXObjectNames()) {
                    PDXObject x = resources.getXObject(name);
                    if (x instanceof PDImageXObject img && img.getSoftMask() != null) masked.add(img.getCOSObject());
                }
                for (int n = 0; n < masked.size(); n++) pages.add(i + 1);
            }
        }
        return pages;
    }

    @Test
    void withoutAChosenPlacement_noImageIsFaded() throws Exception {
        // Livret de demonstration ordinaire (placement automatique partout) : aucun emplacement, aucune transparence.
        PdfExportService plain = PdfExportPreviewTest.demoService();
        assertFalse(plain.xhtml("1", options("A4", false, "parchment")).contains("id=\"fade-"));
        assertTrue(fadedPages(plain.export("1", options("A4", false, "parchment"))).isEmpty());
    }

    @Test
    void classicThemeAndPrintMode_ignoreTheRequestedPlacements() throws Exception {
        // Classique : rien ne change, les images restent a leur place habituelle.
        String classic = faded.xhtml("1", options("A4", false, "classic"));
        assertFalse(classic.contains("id=\"fade-"));
        assertTrue(fadedPages(faded.export("1", options("A4", false, "classic"))).isEmpty());
        // Impression : pas d'image a fond perdu (encre) -> bandeau borne et image encadree ordinaires.
        String print = faded.xhtml("1", options("A4", true, "parchment"));
        assertFalse(print.contains("id=\"fade-"));
        assertTrue(print.contains("<div class=\"opener fresh\">"));
        assertTrue(fadedPages(faded.export("1", options("A4", true, "parchment"))).isEmpty());
    }

    @Test
    void fadedImages_leaveTheTextFlow_andGetASlotMeasuredAfterLayout() {
        String x = faded.xhtml("1", options("A4", false, "parchment"));
        // Ouverture de l'acte II : un vide de la hauteur du bandeau, en haut d'une nouvelle page, avant son titre.
        int top = x.indexOf("<div class=\"fade-slot fade-top fresh\" id=\"fade-top-");
        assertTrue(top > 0 && top < x.indexOf("id=\"arc-101\""));
        // Fin du chapitre « La foire d'automne » : repere en fin de texte (dans le flux) puis emplacement hors colonnes.
        int mark = x.indexOf("<div class=\"fade-mark\" id=\"fade-mark-0\"></div>");
        int slot = x.indexOf("<div class=\"fade-slot fade-bottom\" id=\"fade-bottom-0\"></div>");
        assertTrue(mark > x.indexOf("id=\"scene-302\"") && mark < slot && slot < x.indexOf("id=\"ch-201\""));
        // Fin de l'acte II : idem, avant la partie suivante.
        assertTrue(x.indexOf("id=\"fade-bottom-2\"") > x.indexOf("id=\"scene-305\""));
        assertTrue(x.indexOf("id=\"fade-bottom-2\"") < x.indexOf("id=\"part-quests\""));
        // Une image a fondre n'est plus dans le texte : le document ne porte que ses 14 autres images... et
        // l'ouverture fondue n'a pas de bandeau encadre.
        assertFalse(x.contains("Les Gués noyés, au petit matin</div>"));
    }

    @Test
    void a4_fadesThreeImages_fullWidthWhenFree_cornerWhenOnlyTheRightColumnIs() throws Exception {
        byte[] pdf = faded.export("1", options("A4", false, "parchment"));
        // Fin de chapitre (colonne de gauche pleine : image dans le coin droit), ouverture de l'acte II,
        // fin de l'acte II (pleine largeur) : trois pages, une image fondue chacune.
        assertEquals(List.of(8, 10, 11), fadedPages(pdf));
        // Le livret garde le meme nombre de pages que le temoin sans fondu, a une page pres.
        try (PDDocument a = PDDocument.load(pdf);
             PDDocument b = PDDocument.load(PdfExportPreviewTest.demoService(true, false)
                     .export("1", options("A4", false, "parchment")))) {
            assertTrue(Math.abs(a.getNumberOfPages() - b.getNumberOfPages()) <= 1);
        }
    }

    @Test
    void whenThereIsNoRoom_theImageFallsBackToAnOrdinaryFigure_andIsNeverLost() throws Exception {
        // Un chapitre dont le texte s'allonge peu a peu : sa derniere page laisse tantot de la place,
        // tantot non. L'image du chapitre est alors soit fondue en bas de page, soit — seconde passe —
        // une image encadree ordinaire a la fin du chapitre. Jamais les deux, jamais aucune.
        int fadedCount = 0, ordinary = 0;
        for (int paragraphs = 4; paragraphs <= 26; paragraphs += 2) {
            byte[] bytes = chapterWithFadedImage(paragraphs).export("1", options("A5", false, "parchment"));
            int masked = fadedPages(bytes).size();
            int images = 0;
            try (PDDocument pdf = PDDocument.load(bytes)) {
                for (PDPage page : pdf.getPages()) {
                    PDResources r = page.getResources();
                    if (r == null) continue;
                    for (COSName name : r.getXObjectNames()) {
                        // Le fond parchemin est une image lui aussi : on ne compte que l'illustration.
                        if (r.getXObject(name) instanceof PDImageXObject img
                                && img.getWidth() != PdfParchmentTexture.WIDTH) images++;
                    }
                }
            }
            assertEquals(1, images, paragraphs + " paragraphes : l'illustration parait une fois, fondue ou non");
            assertTrue(masked <= 1);
            if (masked == 1) fadedCount++;
            else ordinary++;
        }
        assertTrue(fadedCount > 0, "aucun cas avec assez de place");
        assertTrue(ordinary > 0, "aucun cas de repli");
    }

    /** Petite campagne d'un chapitre illustre, dont l'unique image est declaree « fondue en bas de page ». */
    private static PdfExportService chapterWithFadedImage(int paragraphs) throws IOException {
        var campaign = com.loremind.infrastructure.persistence.entity.CampaignJpaEntity.builder().id(1L).name("Essai").build();
        var campaigns = mock(com.loremind.infrastructure.persistence.jpa.CampaignJpaRepository.class);
        org.mockito.Mockito.when(campaigns.findById(1L)).thenReturn(java.util.Optional.of(campaign));
        String text = ("Le chemin traverse la foret et rejoint les portes du village, ou les gardiens interrogent "
                + "les voyageurs. ").repeat(4);
        var st = new Structure();
        st.visibleArcs = List.of(com.loremind.infrastructure.persistence.entity.ArcJpaEntity.builder().id(2L).name("Arc")
                .description("Un arc.").build());
        st.chaptersByArc.put(2L, List.of(com.loremind.infrastructure.persistence.entity.ChapterJpaEntity.builder().id(3L)
                .name("Chapitre").description((text + "\n\n").repeat(paragraphs)).illustrationImageIds(List.of("7"))
                .illustrationPlacements(java.util.Map.of("7", "FADE_BOTTOM")).build()));
        st.scenesByChapter.put(3L, List.of());
        var loader = mock(PdfStructureLoader.class);
        org.mockito.Mockito.when(loader.load(campaign)).thenReturn(st);
        var images = mock(ImageJpaRepository.class);
        org.mockito.Mockito.when(images.findById(7L)).thenReturn(java.util.Optional.of(
                com.loremind.infrastructure.persistence.entity.ImageJpaEntity.builder().id(7L).storageKey("k").contentType("image/png").build()));
        var png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new BufferedImage(600, 400, BufferedImage.TYPE_INT_RGB), "png", png);
        var storage = mock(ImageStorage.class);
        org.mockito.Mockito.when(storage.download("k")).thenAnswer(inv -> new java.io.ByteArrayInputStream(png.toByteArray()));
        var encoder = new PdfImageEncoder(images, mock(StoredFileJpaRepository.class), storage, mock(FileStorage.class));
        return new PdfExportService(campaigns, mock(com.loremind.infrastructure.persistence.jpa.NpcJpaRepository.class),
                mock(com.loremind.infrastructure.persistence.jpa.EnemyJpaRepository.class),
                mock(com.loremind.infrastructure.persistence.jpa.RandomTableJpaRepository.class),
                mock(com.loremind.infrastructure.persistence.jpa.GameSystemJpaRepository.class),
                mock(com.loremind.infrastructure.persistence.jpa.LoreNodeJpaRepository.class),
                mock(com.loremind.infrastructure.persistence.jpa.PageJpaRepository.class),
                mock(com.loremind.infrastructure.persistence.jpa.TemplateJpaRepository.class), loader, encoder);
    }

    // ----- Geometrie -----

    @Test
    void bottomImage_fillsFromTheEndOfTheTextToThePageEdge_orIsRefused() {
        PdfExportOptions.PageFormat a4 = PdfExportOptions.PageFormat.A4;
        float pageWidth = 21f * CM, pageHeight = 29.7f * CM;
        // Le texte s'arrete a 14 cm du bas : image du bas de la page jusque-la (moins un filet de marge).
        PdfParchmentDecor.Area area = PdfParchmentDecor.fadeArea(a4, PdfBrushFade.Edge.TOP, 14 * CM, 0.5f, 0.6);
        assertEquals(0, area.x());
        assertEquals(0, area.y());
        assertEquals(pageWidth, area.width(), 0.01);
        assertEquals(14 * CM + 0.5f - 0.3f * CM, area.height(), 0.01);
        // Beaucoup de place : pas plus haute que l'image ne le supporte.
        assertEquals(pageWidth * 0.6f * 1.2f, PdfParchmentDecor.fadeArea(a4, PdfBrushFade.Edge.TOP, 24 * CM, 0.5f, 0.6).height(), 0.01);
        // Moins d'un quart de page : refus (repli).
        assertNull(PdfParchmentDecor.fadeArea(a4, PdfBrushFade.Edge.TOP, 6 * CM, 0.5f, 0.6));
        // Emplacement seul en haut d'une page (la precedente etait pleine) : refus, pas d'image seule sur sa page.
        assertNull(PdfParchmentDecor.fadeArea(a4, PdfBrushFade.Edge.TOP, pageHeight - 2.2f * CM - 0.5f, 0.5f, 0.6));
    }

    @Test
    void openingImage_bleedsToTheTopOfThePage_onlyWhenItStartsThePage() {
        PdfExportOptions.PageFormat a4 = PdfExportOptions.PageFormat.A4;
        float pageHeight = 29.7f * CM, contentTop = pageHeight - 2.2f * CM;
        PdfParchmentDecor.Area first = PdfParchmentDecor.fadeArea(a4, PdfBrushFade.Edge.BOTTOM, contentTop - 200, 200, 0.55);
        assertEquals(contentTop - 200, first.y(), 0.01);
        assertEquals(pageHeight, first.y() + first.height(), 0.01);
        // Sous un titre : l'image commence a son emplacement, sans remonter dans la marge.
        PdfParchmentDecor.Area below = PdfParchmentDecor.fadeArea(a4, PdfBrushFade.Edge.BOTTOM, 300, 200, 0.55);
        assertEquals(300, below.y(), 0.01);
        assertEquals(200, below.height(), 0.01);
    }

    @Test
    void cornerImage_needsTheTextToEndInTheRightColumn() {
        PdfExportOptions.PageFormat a4 = PdfExportOptions.PageFormat.A4;
        float pageWidth = 21f * CM;
        PdfParchmentDecor.Area area = PdfParchmentDecor.cornerArea(a4, 309, 500, 9);
        assertEquals(309 - 0.3f * CM, area.x(), 0.01);
        assertEquals(pageWidth, area.x() + area.width(), 0.01);
        assertEquals(0, area.y());
        assertEquals(Math.min(509 - 0.3f * CM, area.width() * 1.45f), area.height(), 0.01);
        assertNull(PdfParchmentDecor.cornerArea(a4, 48, 500, 9), "texte fini dans la colonne de gauche");
        assertNull(PdfParchmentDecor.cornerArea(a4, 309, 120, 9), "moins d'un quart de page");
    }

    // ----- Masque -----

    @Test
    void mask_isOpaqueAwayFromTheFadedEdge_transparentOnIt_andIrregular() {
        int w = 300, h = 200;
        BufferedImage top = PdfBrushFade.mask(w, h, PdfBrushFade.Edge.TOP, 7);
        BufferedImage bottom = PdfBrushFade.mask(w, h, PdfBrushFade.Edge.BOTTOM, 7);
        BufferedImage corner = PdfBrushFade.mask(w, h, PdfBrushFade.Edge.TOP_LEFT, 7);
        Set<Integer> edgeHeights = new HashSet<>();
        for (int x = 0; x < w; x++) {
            assertEquals(0, top.getRaster().getSample(x, 0, 0), "rien au ras du bord fondu");
            assertEquals(255, top.getRaster().getSample(x, h - 1, 0), "image pleine a l'oppose");
            assertEquals(0, bottom.getRaster().getSample(x, h - 1, 0));
            assertEquals(255, bottom.getRaster().getSample(x, 0, 0));
            // Meme trait, retourne.
            assertEquals(top.getRaster().getSample(x, 40, 0), bottom.getRaster().getSample(x, h - 1 - 40, 0));
            int y = 0;
            while (top.getRaster().getSample(x, y, 0) < 128) y++;
            edgeHeights.add(y);
            assertTrue(y < h * PdfBrushFade.FADE_ZONE, "le trait reste dans la zone du bord");
        }
        assertTrue(edgeHeights.size() > 8, "bord irregulier, pas une ligne droite : " + edgeHeights);
        for (int y = 0; y < h; y++) assertEquals(0, corner.getRaster().getSample(0, y, 0), "bord gauche fondu lui aussi");
        assertEquals(255, corner.getRaster().getSample(w - 1, h - 1, 0));
        // Calcule, donc reproductible : deux exports donnent la meme image.
        BufferedImage again = PdfBrushFade.mask(w, h, PdfBrushFade.Edge.TOP, 7);
        for (int x = 0; x < w; x += 7) for (int y = 0; y < h; y += 5) {
            assertEquals(top.getRaster().getSample(x, y, 0), again.getRaster().getSample(x, y, 0));
        }
    }

    @Test
    void fadedImage_isAJpegWithAGrayscaleSoftMask() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            BufferedImage rgb = new BufferedImage(400, 240, BufferedImage.TYPE_INT_RGB);
            PDImageXObject image = PdfBrushFade.image(doc, rgb, PdfBrushFade.Edge.TOP, 3);
            assertEquals("jpg", image.getSuffix());
            assertNotNull(image.getSoftMask());
            assertEquals(200, image.getSoftMask().getWidth(), "masque a demi-resolution");
            assertEquals("DeviceGray", image.getSoftMask().getColorSpace().getName());
        }
    }
}
