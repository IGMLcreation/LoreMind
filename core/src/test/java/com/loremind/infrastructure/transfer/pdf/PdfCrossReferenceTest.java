package com.loremind.infrastructure.transfer.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.PDFTextStripperByArea;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Renvois du livret : une fiche (PNJ, adversaire) citee dans le texte recoit sa page et un
 * lien interne ; dans le PDF rendu, chaque lien mene a la page annoncee, dans les deux themes.
 * Sans Spring ni base : la campagne de demonstration de {@link PdfExportPreviewTest}.
 */
class PdfCrossReferenceTest {

    private static final Pattern PAGE_REF = Pattern.compile("\\(p\\.\\s*(\\d+)\\)");
    private static PdfExportService service;

    @BeforeAll
    static void demo() throws Exception {
        service = PdfExportPreviewTest.demoService();
    }

    private static String npcRef(String id, String text) {
        return "<a class=\"xref\" href=\"#npc-" + id + "\">" + text + "</a> <a class=\"pref\" href=\"#npc-" + id + "\"></a>";
    }

    @Test
    void sheetsCitedInTheText_getAPageReferenceAndALink() {
        String x = service.xhtml("1", PdfExportOptions.defaults().withShortNameRefs(false));
        // Nom complet, dans le texte d'une quete et dans une table aleatoire.
        assertTrue(x.contains(npcRef("801", "Bertoul le colporteur") + " a disparu la veille de la foire"));
        // Article contracte : « du Maitre de Jais » cite la fiche « Le Maitre de Jais ».
        assertTrue(x.contains("vrai nom du " + npcRef("802", "Maître de Jais") + " avant l'acte III"));
        // Adversaire cite dans une table aleatoire, sans majuscule obligatoire.
        assertTrue(x.contains("Une <a class=\"xref\" href=\"#enemy-851\">Sentinelle de cendre</a> "
                + "<a class=\"pref\" href=\"#enemy-851\"></a> émerge de la vase"));
        // Option decochee : un prenom seul n'est pas repere.
        assertFalse(x.contains(">Maëlis</a>"));
        // Jamais dans le titre de la fiche elle-meme, ni dans le sommaire.
        assertTrue(x.contains("<div class=\"persona-name\">Bertoul le colporteur</div>"));
        assertTrue(x.contains("<a href=\"#quest-900\">Retrouver le colporteur</a>"));
    }

    @Test
    void shortNames_areRecognisedByDefault_andCanBeTurnedOff() {
        String x = service.xhtml("1", PdfExportOptions.defaults());
        assertTrue(x.contains(npcRef("800", "Maëlis") + " ment sur son passé"));
        assertTrue(x.contains(npcRef("800", "Maëlis") + " observe les PJ depuis l'alcôve nord"));
        assertTrue(PdfExportOptions.defaults().shortNameRefs());
        assertTrue(PdfExportOptions.parse(null, null, null, null, null, null, null).shortNameRefs());
        assertTrue(PdfExportOptions.parse(null, null, null, null, null, null, true).shortNameRefs());
        assertFalse(PdfExportOptions.parse(null, null, null, null, null, null, false).shortNameRefs());
        assertEquals(PdfExportOptions.defaults(), PdfExportOptions.parse(null, null, null, null, null));
    }

    @Test
    void gmIndex_listsTheScenesWhereEachNpcIsCited() {
        String x = service.xhtml("1", PdfExportOptions.defaults().withShortNameRefs(true));
        int index = x.indexOf("id=\"annex-npcs\"");
        assertTrue(index > 0);
        String npcIndex = x.substring(index, x.indexOf("id=\"annex-enemies\""));
        assertTrue(npcIndex.contains("<th>Apparaît dans</th>"));
        // Maelis : citee dans les notes de l'auberge (scene 300) et du premier sceau (scene 305).
        String row = npcIndex.substring(npcIndex.indexOf("href=\"#npc-800\""));
        row = row.substring(0, row.indexOf("</tr>"));
        assertTrue(row.contains("href=\"#scene-300\""), row);
        assertTrue(row.contains("href=\"#scene-305\""), row);
        // Bertoul : cite dans le texte d'une quete, pas dans une scene.
        String bertoul = npcIndex.substring(npcIndex.indexOf("href=\"#npc-801\""));
        assertTrue(bertoul.substring(0, bertoul.indexOf("</tr>")).contains("href=\"#quest-900\""), bertoul);
    }

    @Test
    void aSheetOutsideTheBooklet_isNeverReferenced() {
        // Sans la partie PNJ : aucun renvoi vers une fiche de PNJ, ni numero de page ni lien mort.
        String noNpcs = service.xhtml("1", PdfExportOptions.parse("gm", "A4", false,
                "NARRATIVE,QUESTS,ENEMIES,TABLES", null, null, true));
        assertFalse(noNpcs.contains("href=\"#npc-"));
        assertTrue(noNpcs.contains("Bertoul le colporteur a disparu la veille de la foire"));
        assertTrue(noNpcs.contains("href=\"#enemy-851\""));

        // Version joueurs sans bestiaire : les adversaires cites restent du texte simple, et
        // aucun texte reserve au MJ n'est revele par un renvoi.
        String player = service.xhtml("1", PdfExportOptions.parse("player", "A4", false,
                "NARRATIVE,NPCS,TABLES", null, null, true));
        assertFalse(player.contains("href=\"#enemy-"));
        assertFalse(player.contains("ment sur son passé"));
        assertFalse(player.contains("annex-npcs"));
        assertTrue(player.contains("Une Sentinelle de cendre émerge de la vase"));
    }

    @Test
    void everyInternalLink_landsOnThePageItAnnounces_inBothThemes() throws Exception {
        for (String theme : List.of("classic", "parchment")) {
            for (String format : List.of("A4", "A5")) {
                PdfExportOptions options = PdfExportOptions.parse("gm", format, false, null, null, theme, true);
                try (PDDocument pdf = PDDocument.load(service.export("1", options))) {
                    checkLinks(pdf, theme + " " + format);
                }
            }
        }
    }

    /** Un lien interne du PDF : texte sous le lien, page de depart et page d'arrivee (a partir de 1). */
    private record Link(String text, int fromPage, int toPage) {}

    private static void checkLinks(PDDocument pdf, String label) throws IOException {
        List<Link> links = links(pdf);
        List<String> pageTexts = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper();
        for (int p = 1; p <= pdf.getNumberOfPages(); p++) {
            stripper.setStartPage(p);
            stripper.setEndPage(p);
            pageTexts.add(fold(stripper.getText(pdf)));
        }
        int pageRefs = 0, sheetLinks = 0;
        for (Link link : links) {
            assertTrue(link.toPage() >= 1 && link.toPage() <= pdf.getNumberOfPages(), label + " : lien mort " + link);
            Matcher m = PAGE_REF.matcher(link.text());
            if (m.find()) {
                assertEquals(link.toPage(), Integer.parseInt(m.group(1)),
                        label + " : le numero imprime n'est pas la page du lien " + link);
                pageRefs++;
            }
        }
        // Les fiches citees : le lien pose sur le nom arrive sur la page de la fiche.
        for (String name : List.of("Bertoul le colporteur", "Maëlis", "Maître de Jais", "Sentinelle de cendre",
                "Sbire des masques de suie")) {
            List<Link> named = links.stream().filter(l -> fold(l.text()).equals(fold(name))).toList();
            assertFalse(named.isEmpty(), label + " : aucun lien sur « " + name + " »");
            for (Link link : named) {
                assertTrue(pageTexts.get(link.toPage() - 1).contains(fold(name)),
                        label + " : « " + name + " » absent de la page " + link.toPage());
                sheetLinks++;
            }
        }
        assertTrue(pageRefs > 25, label + " : " + pageRefs + " renvois de page cliquables");
        assertTrue(sheetLinks > 10, label + " : " + sheetLinks + " liens vers des fiches");
    }

    private static List<Link> links(PDDocument pdf) throws IOException {
        List<Link> out = new ArrayList<>();
        for (int p = 0; p < pdf.getNumberOfPages(); p++) {
            PDPage page = pdf.getPage(p);
            PDFTextStripperByArea area = new PDFTextStripperByArea();
            List<PDAnnotationLink> onPage = new ArrayList<>();
            for (PDAnnotation a : page.getAnnotations()) {
                if (!(a instanceof PDAnnotationLink link) || !(link.getAction() instanceof PDActionGoTo)) continue;
                PDRectangle r = link.getRectangle();
                // Repere de l'extraction : origine en haut a gauche.
                area.addRegion("l" + onPage.size(), new Rectangle2D.Float(r.getLowerLeftX() - 1,
                        page.getMediaBox().getHeight() - r.getUpperRightY() - 1, r.getWidth() + 2, r.getHeight() + 2));
                onPage.add(link);
            }
            if (onPage.isEmpty()) continue;
            area.extractRegions(page);
            for (int i = 0; i < onPage.size(); i++) {
                PDDestination dest = ((PDActionGoTo) onPage.get(i).getAction()).getDestination();
                int target = dest instanceof PDPageDestination pd ? pd.retrievePageNumber() + 1 : -1;
                out.add(new Link(area.getTextForRegion("l" + i).strip(), p + 1, target));
            }
        }
        return out;
    }

    /** Comparaison de texte extrait du PDF : casse, espaces et accents decomposes neutralises. */
    private static String fold(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replace(' ', ' ').replaceAll("\\s+", " ").strip();
    }
}
