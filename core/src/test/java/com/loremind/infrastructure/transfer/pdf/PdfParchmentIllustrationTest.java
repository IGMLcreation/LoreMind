package com.loremind.infrastructure.transfer.pdf;

import com.loremind.domain.files.ports.FileStorage;
import com.loremind.domain.images.ports.ImageStorage;
import com.loremind.infrastructure.persistence.entity.ImageJpaEntity;
import com.loremind.infrastructure.persistence.jpa.ImageJpaRepository;
import com.loremind.infrastructure.persistence.jpa.StoredFileJpaRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Illustrations du theme « Parchemin » : planche pleine page, bandeaux d'ouverture, image
 * habillee par le texte, portraits encadres, legendes — et rien de tout cela dans le theme
 * classique. Les donnees sont celles du livret de demonstration ({@link PdfExportPreviewTest}).
 */
class PdfParchmentIllustrationTest {

    private static final String PLATE = "<div class=\"plate\">";
    private static final String PART = "<h1 class=\"part\" id=\"part-narrative\">";

    private static PdfExportService service;

    @BeforeAll
    static void demo() throws Exception {
        service = PdfExportPreviewTest.demoService();
    }

    private static String parchment(String edition, String format, boolean print) {
        return service.xhtml("1", PdfExportOptions.parse(edition, format, print, null, null, "parchment"));
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) n++;
        return n;
    }

    @Test
    void classicBooklet_hasNoneOfTheParchmentIllustrationLayout() {
        String x = service.xhtml("1", PdfExportOptions.defaults());
        for (String marker : List.of("class=\"frame\"", "figure-lead", PLATE, "class=\"opener", "class=\"balanced\"",
                "class=\"gallery\"", "@page plate")) {
            assertFalse(x.contains(marker), marker);
        }
        // Les legendes simulees du livret de demonstration ne servent qu'au theme Parchemin.
        assertFalse(x.contains("Le Chaudron Fêlé</div>"));
        // Illustrations a leur place historique, sans cadre.
        assertTrue(x.contains("<div class=\"illus\"><img style=\"width:"));
    }

    @Test
    void arcOpensOnAFullPagePlate_placedBeforeThePartTitle_andNotRepeated() {
        String x = parchment("gm", "A4", false);
        assertEquals(1, count(x, PLATE), "une seule planche : celle de l'acte I (image en hauteur)");
        assertTrue(x.indexOf(PLATE) < x.indexOf(PART), "la planche precede le titre de la partie");
        // L'image est a la taille exacte de la page (recadree avant d'etre posee), un cheveu en dessous.
        assertTrue(x.contains(PLATE + "<img style=\"width:21.00cm;height:29.67cm\""));
        // La legende (simulee dans la demonstration) est sur la planche, une seule fois.
        assertEquals(1, count(x, "La Tour de Jais, vue des remparts de Valfroide</div>"));
        // Formats : la page nommee suit le format du livret.
        assertTrue(parchment("gm", "A5", false).contains(PLATE + "<img style=\"width:14.80cm;height:20.97cm\""));
        assertTrue(parchment("gm", "LETTER", false).contains(PLATE + "<img style=\"width:21.59cm;height:27.91cm\""));
    }

    @Test
    void printMode_hasNoFullPageImage() {
        String x = parchment("gm", "A4", true);
        assertFalse(x.contains(PLATE), "economie d'encre : pas de planche a fond perdu");
        assertFalse(x.contains("cover-illustrated\">"));
        // L'image de l'acte I reste, en bandeau borne, sous le titre de la partie.
        int part = x.indexOf(PART);
        int opener = x.indexOf("<div class=\"opener\">", part);
        assertTrue(opener > part && opener < x.indexOf("id=\"arc-100\""));
    }

    @Test
    void landscapeImages_openArcsChaptersAndQuestsOnAFullWidthBanner() {
        String x = parchment("gm", "A4", false);
        // Acte II (image en paysage) : bandeau en haut d'une nouvelle page, avant le titre de l'arc.
        int arc2 = x.indexOf("id=\"arc-101\"");
        int banner2 = x.lastIndexOf("<div class=\"opener fresh\">", arc2);
        assertTrue(banner2 > x.indexOf("id=\"ch-201\""), "le bandeau de l'acte II suit le dernier chapitre de l'acte I");
        assertTrue(x.substring(banner2, arc2).contains("Les Gués noyés, au petit matin</div>"));
        // Le bandeau est hors du flux en colonnes, qui reprend aussitot apres.
        assertTrue(x.substring(banner2, arc2).endsWith("</div><div class=\"editorial-flow\"><div class=\"arc\"><h2 class=\"arc-head\" "));
        // Quete libre : bandeau avant son titre.
        int quest = x.indexOf("id=\"quest-902\"");
        assertTrue(x.lastIndexOf("Le vieux moulin</div>", quest) > x.indexOf("id=\"quest-900\""));
        // Chaque image d'ouverture n'apparait qu'une fois (pas de reprise dans le texte).
        for (String caption : List.of("Les Gués noyés, au petit matin</div>", "Valfroide, un soir de foire</div>",
                "Le seuil de la crypte</div>", "Le vieux moulin</div>")) {
            assertEquals(1, count(x, caption), caption);
        }
    }

    @Test
    void arcTextBeforeAChapterBanner_isBalancedOnTwoColumns_onlyInColumnFormats() {
        String x = parchment("gm", "A4", false);
        int arc = x.indexOf("id=\"arc-100\"");
        int chapter = x.indexOf("id=\"ch-200\"");
        String between = x.substring(arc, chapter);
        assertTrue(between.contains("<table class=\"balanced\"><tr><td class=\"bl\"><div class=\"lead\">"));
        assertTrue(between.contains("</td><td class=\"br\">"));
        // Tous les champs de l'arc sont toujours la, une fois chacun.
        for (String label : List.of(">Thèmes<", ">Enjeux<", ">Récompenses<", ">Résolution<", ">Notes MJ<")) {
            assertEquals(1, count(between, label), label);
        }
        // Le bandeau du chapitre commence une page : sous le texte de l'arc ET un bandeau, le bas de
        // page serait trop court pour un bloc insecable, que le moteur couperait.
        assertTrue(between.contains("<div class=\"opener fresh\"><div class=\"figure center\""));

        // Une colonne (A5) : rien a equilibrer, et le bandeau d'un chapitre suit simplement le texte.
        String a5 = parchment("gm", "A5", false);
        assertFalse(a5.contains("class=\"balanced\""));
        assertEquals(1, count(a5, "<div class=\"opener fresh\">"), "seul un arc commence une page en A5");
    }

    @Test
    void sceneImage_isWrappedByTheText_onlyWhenTheTextCoversIt() {
        String x = parchment("gm", "A4", false);
        // Auberge : image en hauteur et resume assez long -> flottante, dans un bloc insecable
        // qui commence au titre de la scene.
        String lead = "<div class=\"scene\"><div class=\"figure-lead\"><div class=\"scene-head\" id=\"scene-300\">";
        assertTrue(x.contains(lead));
        String scene = x.substring(x.indexOf(lead), x.indexOf("id=\"scene-301\""));
        int figure = scene.indexOf("<div class=\"figure wrap\"");
        int summary = scene.indexOf(">Résumé<");
        int readAloud = scene.indexOf("<div class=\"box readaloud");
        assertTrue(figure > 0 && figure < summary, "l'image precede le texte qui l'habille");
        // Le bloc se referme avant le premier encadre (qui chevaucherait une image flottante).
        assertTrue(count(scene.substring(0, readAloud), "<div") == count(scene.substring(0, readAloud), "</div>") + 1,
                "seul le bloc de la scene reste ouvert devant l'encadre");
        assertEquals(1, count(scene, "Le Chaudron Fêlé</div>"), "l'image n'est pas reprise en fin de scene");

        // Brume des Gues : image carree mais trois lignes de texte -> pas de flottant, image sur la colonne.
        assertTrue(x.contains("<div class=\"scene\"><div class=\"scene-head\" id=\"scene-304\">"));
        // Embuscade : image en paysage, jamais flottante en deux colonnes.
        assertTrue(x.contains("<div class=\"scene\"><div class=\"scene-head\" id=\"scene-302\">"));
        assertEquals(1, count(x, "figure-lead\"><div class=\"scene-head\""));

        // Edition joueurs : le resume est reserve au MJ, il ne reste pas assez de texte -> pas de flottant,
        // et aucun texte MJ n'a ete glisse a cote de l'image.
        String player = parchment("player", "A4", false);
        assertFalse(player.contains("figure-lead\"><div class=\"scene-head\""));
        assertFalse(player.contains("Les héros prennent leurs quartiers"));
        assertTrue(player.contains("Le Chaudron Fêlé</div>"), "l'illustration reste visible des joueurs");
    }

    @Test
    void portraitsAndFieldImages_areFramed_andCaptionedByTheFieldName() {
        String x = parchment("gm", "A4", false);
        // Portrait : cadre dessine (filets + quatre coins), dans la colonne de la fiche.
        String portrait = "<td class=\"persona-portrait\"><div class=\"figure center\" style=\"width:3.30cm\"><div class=\"frame\"><img ";
        assertEquals(3, count(x, portrait), "trois fiches ont un portrait");
        assertTrue(x.contains("<div class=\"fc tl\"></div><div class=\"fc tr\"></div><div class=\"fc bl\"></div><div class=\"fc br\"></div>"));
        // Champ IMAGE d'une page de lore : image seule habillee par le champ de texte suivant,
        // legende = nom du champ ; plusieurs images = une rangee.
        int view = x.indexOf("<div class=\"caption\">Vue de Valfroide</div>");
        assertTrue(view > 0);
        assertTrue(x.lastIndexOf("<div class=\"figure-lead\">", view) > x.indexOf("id=\"part-lore\""));
        assertTrue(x.indexOf(">Histoire<", view) > view);
        assertEquals(1, count(x, ">Histoire<"), "le champ habillant l'image n'est pas rendu deux fois");
        assertTrue(x.contains("<div class=\"gallery\"><table class=\"gallery-row\"><tr><td>"));
        assertTrue(x.contains("<div class=\"caption\">Blasons</div>"));
    }

    @Test
    void pdf_hasNoBlankPage_andThePageAfterThePlateKeepsItsMargins() throws Exception {
        for (String format : List.of("A4", "A5")) {
            byte[] bytes = service.export("1", PdfExportOptions.parse("gm", format, false, null, null, "parchment"));
            try (PDDocument pdf = PDDocument.load(bytes)) {
                PDFTextStripper stripper = new PDFTextStripper();
                List<String> pages = new java.util.ArrayList<>();
                for (int p = 1; p <= pdf.getNumberOfPages(); p++) {
                    stripper.setStartPage(p);
                    stripper.setEndPage(p);
                    pages.add(stripper.getText(pdf).strip());
                }
                // Aucune page vide (la planche de la demonstration porte une legende, les cartes un titre).
                for (int p = 0; p < pages.size(); p++) assertFalse(pages.get(p).isEmpty(), format + " : page vide " + (p + 1));
                // La planche : rien d'autre que sa legende (ni titre courant, ni numero de page).
                int plate = pages.indexOf("La Tour de Jais, vue des remparts de Valfroide");
                assertTrue(plate > 0, format + " : planche introuvable");
                // La page suivante retrouve le titre courant et son numero : elle n'a pas herite des
                // marges nulles de la planche, et aucune page blanche ne s'est glissee entre les deux.
                String next = pages.get(plate + 1);
                assertTrue(next.contains("Structure narrative"), format);
                // (lettres espacees dans le titre courant : la comparaison ignore les blancs)
                assertTrue(next.toLowerCase().replaceAll("\\s+", "").contains("lescendresdelatourdejais"),
                        format + " : titre courant absent");
                assertTrue(next.lines().anyMatch(line -> line.strip().equals(String.valueOf(plate + 2))),
                        format + " : numero de page absent");
            }
        }
    }

    // ----- Briques -----

    @Test
    void balanced_splitsBlocksIntoTwoColumnsOfSimilarHeight() {
        PdfFigures.Measure m = new PdfFigures.Measure(8.4, 25.5, 11, true);
        String a = "<div class=\"field\">" + "a".repeat(600) + "</div>";
        String b = "<div class=\"field\"><span class=\"field-label\">B</span>" + "b".repeat(250) + "<ul><li>x</li></ul></div>";
        String c = "<div class=\"box secret\"><div class=\"box-label\">C</div>" + "c".repeat(300) + "</div>";
        assertEquals("<table class=\"balanced\"><tr><td class=\"bl\">" + a + "</td><td class=\"br\">" + b + c + "</td></tr></table>",
                PdfFigures.balanced(a + b + c, m));
        assertNull(PdfFigures.balanced(a, m), "un seul bloc : rien a repartir");
        assertNull(PdfFigures.balanced(a + "<div class=\"illus\"><img src=\"x\"/></div>", m), "une image : hauteur inconnue");
        assertNull(PdfFigures.balanced(("<div>" + "x".repeat(4000) + "</div>").repeat(4), m), "trop long pour une page");
    }

    @Test
    void lead_floatsOnlyWhenTheFormatAndTheTextAllowIt() {
        PdfImage tall = new PdfImage("data:x", 800, 1000);
        PdfImage wide = new PdfImage("data:x", 1200, 800);
        PdfFigures.Measure columns = new PdfFigures.Measure(8.4, 25.5, 11, true);
        PdfFigures.Measure single = new PdfFigures.Measure(12.2, 17.7, 9.9, false);
        StringBuilder body = new StringBuilder();
        String longText = "x".repeat(700);

        assertTrue(PdfFigures.lead(body, tall, null, columns, List.of(longText)).used());
        assertFalse(PdfFigures.lead(body, wide, null, columns, List.of(longText)).used(), "paysage en deux colonnes");
        assertTrue(PdfFigures.lead(body, wide, null, single, List.of(longText)).used(), "paysage sur une colonne");
        assertFalse(PdfFigures.lead(body, tall, null, columns, List.of("court")).used(), "texte trop court");
        assertFalse(PdfFigures.lead(body, tall, null, columns, List.of("x".repeat(9000))).used(), "bloc insecable trop haut");
        assertFalse(PdfFigures.lead(body, null, null, columns, List.of(longText)).used());

        // Le bloc se referme de lui-meme quand le texte ecrit couvre l'image.
        PdfFigures.Lead lead = PdfFigures.lead(body, tall, "Légende", columns, java.util.Arrays.asList(null, longText));
        lead.open();
        lead.figure();
        lead.after(null);
        assertEquals(count(body.toString(), "<div"), count(body.toString(), "</div>") + 1, "bloc encore ouvert");
        body.append("<p>texte</p>");
        lead.after(longText);
        assertTrue(body.toString().endsWith("<p>texte</p></div>"));
        assertTrue(body.toString().startsWith("<div class=\"figure-lead\"><div class=\"figure wrap\""));
        assertTrue(body.toString().contains("<div class=\"caption\">Légende</div>"));
        lead.close();
        assertEquals(1, count(body.toString(), "<p>texte</p></div>"), "fermeture unique");
    }

    @Test
    void plate_isReservedForImagesCloseToThePageShape() {
        PdfExportOptions.PageFormat a4 = PdfExportOptions.PageFormat.A4;
        assertTrue(PdfFigures.plateShaped(new PdfImage("data:x", 1000, 1400), a4));
        assertTrue(PdfFigures.plateShaped(new PdfImage("data:x", 1000, 1250), a4));
        assertFalse(PdfFigures.plateShaped(new PdfImage("data:x", 1000, 1000), a4), "carree : on perdrait un tiers de l'image");
        assertFalse(PdfFigures.plateShaped(new PdfImage("data:x", 1500, 900), a4));
        assertFalse(PdfFigures.plateShaped(new PdfImage("data:x", 600, 1400), a4), "tres etroite");
    }

    @Test
    void encoder_cropsToTheRequestedShape_flattensTransparency_andHasNoCaptionOfItsOwn() throws Exception {
        var imageRepo = mock(ImageJpaRepository.class);
        var storage = mock(ImageStorage.class);
        when(imageRepo.findById(1L)).thenReturn(Optional.of(
                ImageJpaEntity.builder().id(1L).storageKey("k").contentType("image/png").build()));
        // Image 400 x 200, entierement transparente.
        BufferedImage src = new BufferedImage(400, 200, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(src, "png", png);
        when(storage.download("k")).thenAnswer(inv -> new ByteArrayInputStream(png.toByteArray()));
        PdfImageEncoder encoder = new PdfImageEncoder(imageRepo, mock(StoredFileJpaRepository.class), storage,
                mock(FileStorage.class));

        PdfImage whole = encoder.image("1", 1500);
        assertEquals(400, whole.w());
        assertEquals(200, whole.h());
        assertEquals(Color.WHITE.getRGB(), pixel(whole), "transparence sur blanc par defaut (theme classique)");

        PdfImage page = encoder.image("1", PdfImageEncoder.Spec.of(1500).cropped(21.0 / 29.7).matte(new Color(0xf8f2de)));
        assertEquals(200, page.h());
        assertEquals(141, page.w(), "recadree au rapport de la page, sans deformation");
        Color matte = new Color(pixel(page));
        assertTrue(Math.abs(matte.getRed() - 0xf8) < 4 && Math.abs(matte.getBlue() - 0xde) < 4, matte.toString());

        // Le modele ne porte pas de legende : un export reel n'en affiche aucune.
        assertNull(encoder.caption("1"));
    }

    private static int pixel(PdfImage img) throws Exception {
        byte[] jpeg = Base64.getDecoder().decode(img.uri().substring(img.uri().indexOf(',') + 1));
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(jpeg));
        return decoded.getRGB(decoded.getWidth() / 2, decoded.getHeight() / 2);
    }
}
