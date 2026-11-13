package com.loremind.infrastructure.transfer.pdf;

import com.loremind.infrastructure.transfer.pdf.PdfExportOptions.Theme;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Theme « Parchemin » : option lue depuis la requete, habillage du document, fond parchemin
 * embarque une seule fois, et theme classique laisse intact. Sans Spring ni base : la
 * campagne de demonstration de {@link PdfExportPreviewTest}.
 */
class PdfParchmentThemeTest {

    private static PdfExportService service;

    @BeforeAll
    static void demo() throws Exception {
        service = PdfExportPreviewTest.demoService();
    }

    private static PdfExportOptions parchment(String format, boolean print) {
        return PdfExportOptions.parse("gm", format, print, null, null, "parchment");
    }

    @Test
    void theme_isReadFromTheRequest_andDefaultsToClassic() {
        assertEquals(Theme.CLASSIC, PdfExportOptions.defaults().theme());
        assertEquals(Theme.CLASSIC, PdfExportOptions.parse(null, null, null, null, null).theme());
        assertEquals(Theme.CLASSIC, PdfExportOptions.parse(null, null, null, null, null, "vellum").theme());
        assertEquals(Theme.PARCHMENT, PdfExportOptions.parse(null, null, null, null, null, " Parchment ").theme());
        assertEquals(PdfExportOptions.defaults(), PdfExportOptions.parse(null, null, null, null, null, "classic"));
        assertTrue(parchment("A4", false).parchmentBackground());
        assertFalse(parchment("A4", true).parchmentBackground(), "pas de fond en mode impression");
    }

    @Test
    void classicBooklet_ignoresEverythingFromTheParchmentTheme() {
        String x = service.xhtml("1", PdfExportOptions.defaults());
        assertFalse(x.contains("Crimson Text"));
        assertFalse(x.contains("Cinzel"));
        assertFalse(x.contains("dropcap"));
        assertFalse(x.contains("statblock"));
        assertTrue(x.contains("<span class=\"field-label\">Description</span>Le vent du nord"));
    }

    @Test
    void parchmentBooklet_usesItsFontsOpeningTextAndStatBlocks() {
        String x = service.xhtml("1", parchment("A4", false));
        assertTrue(x.contains("font-family: 'Crimson Text', 'DejaVu Serif', 'DejaVu Sans', serif"));
        assertTrue(x.contains("font-family: 'Cinzel', 'DejaVu Serif', serif"));
        assertFalse(x.contains("__TITLE_FONT__"));
        // L'ouverture de l'arc : texte courant sans libelle, lettrine sur un paragraphe long.
        assertTrue(x.contains("<p class=\"prose has-dropcap\"><span class=\"dropcap\">L</span>e vent du nord"));
        // Un texte court garde un paragraphe simple (la lettrine depasserait).
        assertTrue(x.contains("<div class=\"lead\"><p class=\"prose\">Arrivée à Valfroide"));
        // Adversaires en bloc de statistiques, pas les PNJ.
        assertTrue(x.contains("<div class=\"card statblock\" id=\"enemy-850\">"));
        assertTrue(x.contains("<div class=\"card\" id=\"npc-800\">"));
        // Narration en colonnes en A4 et Letter, une colonne en A5.
        assertTrue(x.contains("<div class=\"editorial-flow\">"));
        assertTrue(service.xhtml("1", parchment("LETTER", false)).contains("<div class=\"editorial-flow\">"));
        assertFalse(service.xhtml("1", parchment("A5", false)).contains("<div class=\"editorial-flow\">"));
    }

    @Test
    void parchmentBooklet_playerEditionStillHidesGmContent() {
        String x = service.xhtml("1", PdfExportOptions.parse("player", "A4", false, null, null, "parchment"));
        assertFalse(x.contains("class=\"dropcap\""), "les textes d'ouverture sont reserves au MJ");
        assertFalse(x.contains("Arrivée à Valfroide en pleine foire"));
        assertFalse(x.contains("Maëlis ment sur son passé"));
        assertTrue(x.contains("À lire aux joueurs"));
    }

    @Test
    void parchmentBackground_isEmbeddedOnce_coversLandscapeMaps_andSkipsCoverArt() throws Exception {
        byte[] bytes = service.export("1", parchment("A4", false));
        try (PDDocument pdf = PDDocument.load(bytes)) {
            Set<COSBase> textures = new HashSet<>();
            int textured = 0, landscapes = 0;
            for (int i = 0; i < pdf.getNumberOfPages(); i++) {
                PDPage page = pdf.getPage(i);
                PDImageXObject texture = texture(page);
                if (i == 0) {
                    assertNull(texture, "pas de parchemin sous la couverture illustree");
                } else {
                    assertNotNull(texture, "fond parchemin attendu page " + (i + 1));
                    textures.add(texture.getCOSObject());
                    textured++;
                    if (page.getMediaBox().getWidth() > page.getMediaBox().getHeight()) landscapes++;
                }
            }
            assertTrue(textured > 5);
            assertEquals(2, landscapes, "les deux cartes en paysage sont elles aussi sur parchemin");
            assertEquals(1, textures.size(), "une seule image partagee par toutes les pages");
            assertTrue(pdf.getNumberOfPages() > 10);

            Set<String> fonts = fontNames(pdf);
            assertTrue(fonts.stream().anyMatch(f -> f.contains("CrimsonText")), fonts.toString());
            assertTrue(fonts.stream().anyMatch(f -> f.contains("Cinzel")), fonts.toString());

            // Accents et ligatures francaises restent du texte (recherche, copier-coller).
            String text = new PDFTextStripper().getText(pdf);
            assertTrue(text.contains("L'auberge du Chaudron Fêlé") || text.contains("L'AUBERGE DU CHAUDRON FÊLÉ"));
            assertTrue(text.contains("Nœuds liés"));
            assertTrue(text.contains("≈ 2 000"), "glyphe absent de la police de texte : repli DejaVu");
        }
        // Le fond ne pese presque rien : le livret reste dans l'ordre de grandeur du classique.
        byte[] classic = service.export("1", PdfExportOptions.defaults());
        assertTrue(PdfParchmentTexture.jpeg().length < 100_000);
        assertTrue(bytes.length < classic.length + 150_000,
                "parchemin " + bytes.length + " octets, classique " + classic.length);
    }

    @Test
    void parchmentCover_bleedsInEveryFormat_andBackgroundIsDroppedWhenPrinting() throws Exception {
        // Couverture illustree a fond perdu en A5 comme en A4 : pas de parchemin dessous, et elle
        // tient sur UNE page (la suivante est la page de credits, sur parchemin).
        try (PDDocument pdf = PDDocument.load(service.export("1", parchment("A5", false)))) {
            assertNull(texture(pdf.getPage(0)));
            assertNotNull(texture(pdf.getPage(1)));
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(2);
            stripper.setEndPage(2);
            assertTrue(stripper.getText(pdf).contains("Crédits"), "la page 2 est la page de credits");
        }
        try (PDDocument pdf = PDDocument.load(service.export("1", parchment("A4", true)))) {
            for (PDPage page : pdf.getPages()) assertNull(texture(page), "mode impression : aucun fond");
        }
        String print = service.xhtml("1", parchment("A4", true));
        assertTrue(print.contains(".readaloud, .secret, .combat, .warning, .card { background: none; }"));
        assertFalse(print.contains("cover-illustrated\">"), "pas de couverture a fond perdu en impression");
    }

    @Test
    void texture_isDeterministic() {
        assertArrayEquals(PdfParchmentTexture.jpeg(), PdfParchmentTexture.jpeg());
        int[] a = PdfParchmentTexture.render().getRGB(0, 0, PdfParchmentTexture.WIDTH, 40, null, 0, PdfParchmentTexture.WIDTH);
        int[] b = PdfParchmentTexture.render().getRGB(0, 0, PdfParchmentTexture.WIDTH, 40, null, 0, PdfParchmentTexture.WIDTH);
        assertTrue(Arrays.equals(a, b));
    }

    /** L'image de fond de la page (reconnue a ses dimensions), ou null. */
    private static PDImageXObject texture(PDPage page) throws IOException {
        PDResources resources = page.getResources();
        if (resources == null) return null;
        for (COSName name : resources.getXObjectNames()) {
            PDXObject x = resources.getXObject(name);
            if (x instanceof PDImageXObject img && img.getWidth() == PdfParchmentTexture.WIDTH
                    && img.getHeight() == PdfParchmentTexture.HEIGHT) {
                return img;
            }
        }
        return null;
    }

    private static Set<String> fontNames(PDDocument pdf) throws IOException {
        Set<String> names = new HashSet<>();
        for (PDPage page : pdf.getPages()) {
            PDResources resources = page.getResources();
            if (resources == null) continue;
            for (COSName name : resources.getFontNames()) {
                PDFont font = resources.getFont(name);
                if (font != null && font.getName() != null) names.add(font.getName());
            }
        }
        return names;
    }
}
