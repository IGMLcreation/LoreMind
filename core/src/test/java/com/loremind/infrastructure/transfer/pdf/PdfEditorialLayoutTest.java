package com.loremind.infrastructure.transfer.pdf;

import com.loremind.infrastructure.persistence.entity.*;
import com.loremind.infrastructure.persistence.jpa.*;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Verifie le PDF rendu, sans Spring ni connexion a une base de donnees. */
class PdfEditorialLayoutTest {
    private static final String PROSE = "Le chemin traverse la foret et rejoint les portes du village. "
            + "Les voyageurs observent les traces sur le sol et interrogent les gardiens. ";

    private PdfExportService service(List<SceneJpaEntity> scenes) {
        var campaign = CampaignJpaEntity.builder().id(1L).name("Le chemin des brumes").build();
        var campaigns = mock(CampaignJpaRepository.class);
        when(campaigns.findById(1L)).thenReturn(Optional.of(campaign));
        var st = new Structure();
        st.visibleArcs = List.of(ArcJpaEntity.builder().id(2L).name("Arc").build());
        st.chaptersByArc.put(2L, List.of(ChapterJpaEntity.builder().id(3L).name("Chapitre").build()));
        st.scenesByChapter.put(3L, scenes);
        var loader = mock(PdfStructureLoader.class);
        when(loader.load(campaign)).thenReturn(st);
        return new PdfExportService(campaigns, mock(NpcJpaRepository.class), mock(EnemyJpaRepository.class),
                mock(RandomTableJpaRepository.class), mock(GameSystemJpaRepository.class),
                mock(LoreNodeJpaRepository.class), mock(PageJpaRepository.class), mock(TemplateJpaRepository.class),
                loader, mock(PdfImageEncoder.class));
    }

    @Test
    void longNarrationFlowsThroughBothColumnsWithoutLostOrDuplicatedParagraphs() throws Exception {
        String text = IntStream.range(0, 45).mapToObj(i -> "Repere%03d ".formatted(i) + PROSE.repeat(3))
                .reduce((a, b) -> a + "\n\n" + b).orElseThrow();
        var service = service(List.of(SceneJpaEntity.builder().id(4L).name("La route")
                .playerNarration(text).gmSecretNotes("CONFIDENTIEL").build()));
        try (var pdf = PDDocument.load(service.export("1"))) {
            var reader = new Positions();
            String extracted = reader.getText(pdf);
            for (int i = 0; i < 45; i++) assertEquals(1, count(extracted, "Repere%03d".formatted(i)));
            var markers = reader.lines.stream().filter(l -> l.text.startsWith("Repere")).toList();
            assertTrue(markers.stream().anyMatch(l -> l.x < 150));
            assertTrue(markers.stream().anyMatch(l -> l.x > 300));
            assertTrue(pdf.getNumberOfPages() > 3);
            assertBounds(reader, pdf);
        }
    }

    @Test
    void shortReadAloudBoxesStayTogetherAtColumnAndPageBreaks() throws Exception {
        List<SceneJpaEntity> scenes = IntStream.range(0, 14).mapToObj(i -> SceneJpaEntity.builder()
                .id((long) i + 4).name("Etape " + i)
                .playerNarration("Debut%02d ".formatted(i) + PROSE.repeat(4) + " Fin%02d".formatted(i)).build()).toList();
        try (var pdf = PDDocument.load(service(scenes).export("1"))) {
            var reader = new Positions();
            reader.getText(pdf);
            for (int i = 0; i < 14; i++) {
                String start = "Debut%02d".formatted(i), end = "Fin%02d".formatted(i);
                Line first = reader.lines.stream().filter(l -> l.text.contains(start)).findFirst().orElseThrow();
                Line last = reader.lines.stream().filter(l -> l.text.contains(end)).findFirst().orElseThrow();
                assertEquals(first.page, last.page, "Encadre coupe entre deux pages");
                assertEquals(first.x < 300, last.x < 300, "Encadre coupe entre deux colonnes");
            }
            assertBounds(reader, pdf);
        }
    }

    @Test
    void playerEditionStillOmitsSecretsAndSmallFormatKeepsOneColumn() throws Exception {
        var service = service(List.of(SceneJpaEntity.builder().id(4L).name("La route")
                .playerNarration(PROSE.repeat(8)).gmSecretNotes("CONFIDENTIEL").build()));
        for (String format : List.of("A4", "A5", "LETTER")) {
            var options = PdfExportOptions.parse("player", format, true, "NARRATIVE", null);
            try (var pdf = PDDocument.load(service.export("1", options))) {
                String text = new PDFTextStripper().getText(pdf);
                assertFalse(text.contains("CONFIDENTIEL"));
                assertTrue(text.contains("voyageurs"));
                assertEquals(format.equals("A4"), service.xhtml("1", options).contains("<div class=\"editorial-flow\">"));
            }
        }
    }

    /** Une image de couverture plus haute que l'A4 debordait sur la page 2 et masquait le haut des credits. */
    @Test
    void tallCoverImageIsCroppedToThePageAndDoesNotSpillOntoTheCredits() throws Exception {
        for (int[] size : new int[][]{{600, 1200}, {1000, 1000}}) {
            boolean tall = size[1] > size[0] * 29.7 / 21.0;
            var service = serviceWithCover(size[0], size[1]);
            String x = service.xhtml("1", PdfExportOptions.defaults());
            String uri = x.substring(x.indexOf("src=\"data:image/jpeg;base64,") + 28);
            var art = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(
                    java.util.Base64.getDecoder().decode(uri.substring(0, uri.indexOf('"')))));
            // Image haute : recadree au rapport de la page ; image carree : laissee entiere (ses cotes depassent).
            assertEquals(tall ? 600 : 1000, art.getWidth());
            assertEquals(tall ? 849 : 1000, art.getHeight());
            assertTrue(x.contains(";height:29.7cm;"), "l'image fait exactement la hauteur de la page");
            try (var pdf = PDDocument.load(service.export("1"))) {
                var stripper = new PDFTextStripper();
                stripper.setStartPage(2);
                stripper.setEndPage(2);
                String second = stripper.getText(pdf);
                assertTrue(second.toLowerCase().contains("camille martin"), "la page 2 est la page de credits : " + second);
                // L'image d'essai est noire : si elle debordait, une bande sombre barrerait le haut de la page 2.
                var page = new org.apache.pdfbox.rendering.PDFRenderer(pdf).renderImageWithDPI(1, 30);
                for (int y = 0; y < page.getHeight(); y++) {
                    int dark = 0;
                    for (int px = 0; px < page.getWidth(); px++) {
                        if ((page.getRGB(px, y) & 0xff) < 80) dark++;
                    }
                    assertTrue(dark < page.getWidth() / 2, "bande sombre sur la page de credits, ligne " + y);
                }
            }
        }
    }

    /** Campagne publiee (couverture illustree, credits) dont l'image de couverture a les dimensions donnees. */
    private PdfExportService serviceWithCover(int width, int height) throws IOException {
        var publication = new com.loremind.domain.campaigncontext.CampaignPublication("Sous-titre", "Camille Martin",
                null, null, null, null, "Argument.", null, null, null, "Illustrations : essai", null, "1.0", "7");
        var campaign = CampaignJpaEntity.builder().id(1L).name("Le chemin des brumes").publication(publication).build();
        var campaigns = mock(CampaignJpaRepository.class);
        when(campaigns.findById(1L)).thenReturn(Optional.of(campaign));
        var loader = mock(PdfStructureLoader.class);
        when(loader.load(campaign)).thenReturn(new Structure());
        var images = mock(ImageJpaRepository.class);
        when(images.findById(7L)).thenReturn(Optional.of(
                ImageJpaEntity.builder().id(7L).storageKey("cover").contentType("image/png").build()));
        var png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(width, height,
                java.awt.image.BufferedImage.TYPE_INT_RGB), "png", png);
        var storage = mock(com.loremind.domain.images.ports.ImageStorage.class);
        when(storage.download("cover")).thenAnswer(inv -> new java.io.ByteArrayInputStream(png.toByteArray()));
        var encoder = new PdfImageEncoder(images, mock(StoredFileJpaRepository.class), storage,
                mock(com.loremind.domain.files.ports.FileStorage.class));
        return new PdfExportService(campaigns, mock(NpcJpaRepository.class), mock(EnemyJpaRepository.class),
                mock(RandomTableJpaRepository.class), mock(GameSystemJpaRepository.class),
                mock(LoreNodeJpaRepository.class), mock(PageJpaRepository.class), mock(TemplateJpaRepository.class),
                loader, encoder);
    }

    private static int count(String text, String needle) {
        return (text.length() - text.replace(needle, "").length()) / needle.length();
    }

    private static void assertBounds(Positions reader, PDDocument pdf) {
        for (Line line : reader.lines) {
            var bounds = pdf.getPage(line.page - 1).getMediaBox();
            assertTrue(line.x >= 0 && line.right <= bounds.getWidth() + 1, line.toString());
            assertTrue(line.y >= 0 && line.y <= bounds.getHeight(), line.toString());
        }
    }

    private record Line(String text, int page, float x, float right, float y) {}

    private static class Positions extends PDFTextStripper {
        final List<Line> lines = new ArrayList<>();
        Positions() throws IOException { super(); }
        @Override
        protected void writeString(String text, List<TextPosition> positions) throws IOException {
            if (!positions.isEmpty()) {
                TextPosition first = positions.get(0), last = positions.get(positions.size() - 1);
                lines.add(new Line(text, getCurrentPageNo(), first.getXDirAdj(),
                        last.getXDirAdj() + last.getWidthDirAdj(), first.getYDirAdj()));
            }
            super.writeString(text, positions);
        }
    }
}
