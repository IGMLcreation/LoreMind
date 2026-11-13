package com.loremind.infrastructure.transfer.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.util.Matrix;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;

/**
 * Habillage du theme « Parchemin », dessine APRES la pagination (sous le contenu) : la mise
 * en page, les renvois et le texte ne bougent pas.
 * <ul>
 *   <li>fond parchemin sur chaque page — une seule image embarquee dans le PDF et reutilisee
 *   par toutes les pages (retournee une page sur deux : deux pages en vis-a-vis ne montrent
 *   pas les memes taches ; tournee d'un quart de tour sous les cartes en paysage) ; jamais
 *   en mode impression, ou une carte imprimee reste donc sur blanc ;</li>
 *   <li>filet sous le titre courant et pied de page orne autour du numero de page, sur les
 *   pages portrait.</li>
 * </ul>
 * Seule la couverture illustree a fond perdu n'a pas de parchemin dessous.
 */
final class PdfParchmentDecor {
    private static final Color RED = new Color(0x7a2a1a);
    private static final Color GOLD = new Color(0xb08d4a);
    private static final Color PRINT = new Color(0x8a8a8a);
    private static final float CM = 72f / 2.54f;

    private static final Color PLATE_FILL = new Color(0xf3e6c4);

    private PdfParchmentDecor() {}

    /** Rectangle d'une page, en points PDF (origine en bas a gauche). */
    record Area(float x, float y, float width, float height) {}

    /** Image fondue a dessiner sur une page : zone, pixels deja recadres, bord qui se fond. */
    record Fade(int page, Area area, BufferedImage image, PdfBrushFade.Edge edge, int seed) {}

    /** Part de la hauteur de la page qu'une image fondue en bas de page doit au moins occuper. */
    private static final double FADE_MIN_HEIGHT_RATIO = 0.24;

    /**
     * Zone d'une image fondue, d'apres son emplacement reserve une fois la mise en page faite.
     * <ul>
     *   <li>bord superieur fondu (image de bas de page) : de l'emplacement — la fin du texte —
     *   jusqu'au bas de la page, a fond perdu en bas et sur les cotes ; null s'il reste moins
     *   d'un quart de page, ou si l'emplacement est seul en haut d'une page (rien au-dessus) ;</li>
     *   <li>bord inferieur fondu (bandeau d'ouverture) : l'emplacement lui-meme, prolonge jusqu'au
     *   haut de la page s'il en occupe le debut.</li>
     * </ul>
     *
     * @param slotBottom distance du bas de l'emplacement au bas de la page, en points
     * @param slotHeight hauteur de l'emplacement, en points
     * @param aspect     hauteur / largeur de l'image
     */
    static Area fadeArea(PdfExportOptions.PageFormat format, PdfBrushFade.Edge edge, float slotBottom,
                         float slotHeight, double aspect) {
        float pageWidth = (float) format.widthCm * CM;
        float pageHeight = (float) format.heightCm * CM;
        float contentTop = pageHeight - (float) format.marginTopCm * CM;
        float slotTop = slotBottom + slotHeight;
        boolean firstOnPage = slotTop > contentTop - 3;
        if (edge == PdfBrushFade.Edge.BOTTOM) {
            float top = firstOnPage ? pageHeight : slotTop;
            return new Area(0, slotBottom, pageWidth, top - slotBottom);
        }
        float available = slotTop - 0.3f * CM;
        if (firstOnPage || available < pageHeight * FADE_MIN_HEIGHT_RATIO) return null;
        // Pas plus haute que l'image ne le supporte : au-dela, on n'en verrait qu'une bande etroite.
        float height = (float) Math.min(available, pageWidth * aspect * 1.2);
        return new Area(0, 0, pageWidth, height);
    }

    /**
     * Zone d'une image fondue logee dans le coin inferieur droit, quand la pleine largeur n'est
     * pas libre : en deux colonnes, la colonne de gauche est pleine mais le texte s'arrete plus
     * haut dans celle de droite. De la fin du texte au bas de la page, de la gouttiere au bord
     * droit. Null si le texte finit dans la colonne de gauche ou s'il reste moins d'un quart de page.
     *
     * @param markX      abscisse du repere pose a la fin du texte, en points
     * @param markBottom distance du bas du repere au bas de la page, en points
     */
    static Area cornerArea(PdfExportOptions.PageFormat format, float markX, float markBottom, float markHeight) {
        float pageWidth = (float) format.widthCm * CM;
        float pageHeight = (float) format.heightCm * CM;
        if (markX < pageWidth / 2) return null;
        float available = markBottom + markHeight - 0.3f * CM;
        if (available < pageHeight * FADE_MIN_HEIGHT_RATIO) return null;
        float x = markX - 0.3f * CM;
        float width = pageWidth - x;
        return new Area(x, 0, width, Math.min(available, width * 1.45f));
    }

    /** @param illustratedCover vrai si la premiere page est une couverture illustree a fond perdu */
    static void draw(PDDocument document, PdfExportOptions options, boolean illustratedCover) throws IOException {
        draw(document, options, illustratedCover, List.of());
    }

    /**
     * @param illustratedCover vrai si la premiere page est une couverture illustree a fond perdu
     * @param fades            images fondues, dessinees sur le parchemin et sous le contenu
     */
    static void draw(PDDocument document, PdfExportOptions options, boolean illustratedCover, List<Fade> fades)
            throws IOException {
        PDImageXObject texture = options.parchmentBackground()
                ? JPEGFactory.createFromByteArray(document, PdfParchmentTexture.jpeg()) : null;
        PdfExportOptions.PageFormat format = options.format();
        float folioY = (float) format.marginBottomCm * CM / 2;
        float side = (float) format.marginSideCm * CM;
        // Sous le titre courant (centre dans la marge haute), a distance du contenu.
        float headerRuleDrop = (float) format.marginTopCm * CM * 0.7f;
        for (int i = 0; i < document.getNumberOfPages(); i++) {
            var page = document.getPage(i);
            PDRectangle bounds = page.getMediaBox();
            boolean landscape = bounds.getWidth() > bounds.getHeight();
            boolean cover = i == 0;
            if ((cover && illustratedCover) || ((cover || landscape) && texture == null)) continue;
            Object[] overHeader = null;
            try (var canvas = new PDPageContentStream(document, page,
                    PDPageContentStream.AppendMode.PREPEND, true, true)) {
                canvas.saveGraphicsState();
                if (texture != null && landscape) landscapeBackground(canvas, texture, bounds, i % 2 == 1);
                else if (texture != null) background(canvas, texture, bounds, i % 2 == 1);
                boolean fadedTop = false, fadedBottom = false;
                for (Fade fade : fades) {
                    if (fade.page() != i) continue;
                    PDImageXObject image = PdfBrushFade.image(document, fade.image(), fade.edge(), fade.seed());
                    Area a = fade.area();
                    canvas.drawImage(image, a.x(), a.y(), a.width(), a.height());
                    if (fade.edge() == PdfBrushFade.Edge.TOP) {
                        fadedBottom = true;
                    } else if (fade.edge() == PdfBrushFade.Edge.BOTTOM) {
                        fadedTop = true;
                        if (a.y() + a.height() > bounds.getHeight() - 1) overHeader = new Object[]{image, a};
                    }
                }
                // Titre courant et numero de page sont masques sur la premiere page (cf. export-parchment.css) ;
                // les cartes en paysage ont leur propre pied de page, sans ornement.
                if (!cover && !landscape) {
                    if (!fadedTop) {
                        headerRule(canvas, side, bounds.getWidth() - side, bounds.getHeight() - headerRuleDrop,
                                options.printFriendly());
                    }
                    // Sur une image de bas de page, le numero se lit dans un cartouche clair.
                    if (fadedBottom) folioPlate(canvas, bounds.getWidth() / 2, folioY);
                    else folio(canvas, bounds.getWidth() / 2, folioY, options.printFriendly());
                }
                canvas.restoreGraphicsState();
            }
            if (overHeader != null) {
                // Bandeau a fond perdu en haut : l'image repasse AU-DESSUS du contenu dans la seule
                // marge haute, pour couvrir le titre courant que le moteur y a ecrit.
                float marginTop = (float) format.marginTopCm * CM;
                Area a = (Area) overHeader[1];
                try (var over = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    over.addRect(0, bounds.getHeight() - marginTop, bounds.getWidth(), marginTop);
                    over.clip();
                    over.drawImage((PDImageXObject) overHeader[0], a.x(), a.y(), a.width(), a.height());
                }
            }
        }
    }

    /** Petit cartouche clair sous le numero de page (lisible sur une image sombre). */
    private static void folioPlate(PDPageContentStream c, float center, float y) throws IOException {
        float w = 17, h = 8.5f, k = 0.55f;
        c.setNonStrokingColor(PLATE_FILL);
        c.setStrokingColor(GOLD);
        c.setLineWidth(.6f);
        c.moveTo(center - w, y);
        c.curveTo(center - w, y + h * k, center - w * k, y + h, center, y + h);
        c.curveTo(center + w * k, y + h, center + w, y + h * k, center + w, y);
        c.curveTo(center + w, y - h * k, center + w * k, y - h, center, y - h);
        c.curveTo(center - w * k, y - h, center - w, y - h * k, center - w, y);
        c.closePath();
        c.fillAndStroke();
    }

    private static void background(PDPageContentStream c, PDImageXObject texture, PDRectangle bounds,
                                   boolean mirrored) throws IOException {
        c.saveGraphicsState();
        if (mirrored) c.transform(new Matrix(-1, 0, 0, 1, bounds.getWidth(), 0));
        c.drawImage(texture, 0, 0, bounds.getWidth(), bounds.getHeight());
        c.restoreGraphicsState();
    }

    /** Page en paysage : la meme image, tournee d'un quart de tour (dans un sens ou dans l'autre). */
    private static void landscapeBackground(PDPageContentStream c, PDImageXObject texture, PDRectangle bounds,
                                            boolean reversed) throws IOException {
        c.saveGraphicsState();
        c.transform(reversed ? new Matrix(0, -1, 1, 0, 0, bounds.getHeight())
                : new Matrix(0, 1, -1, 0, bounds.getWidth(), 0));
        c.drawImage(texture, 0, 0, bounds.getHeight(), bounds.getWidth());
        c.restoreGraphicsState();
    }

    private static void headerRule(PDPageContentStream c, float left, float right, float y,
                                   boolean print) throws IOException {
        c.setStrokingColor(print ? PRINT : GOLD);
        c.setLineWidth(.5f);
        c.moveTo(left, y);
        c.lineTo(right, y);
        c.stroke();
    }

    /** De part et d'autre du numero : un fuseau effile termine par un losange. */
    private static void folio(PDPageContentStream c, float center, float y, boolean print) throws IOException {
        c.setNonStrokingColor(print ? PRINT : GOLD);
        for (int side : new int[]{-1, 1}) {
            float inner = center + side * 15, outer = center + side * 62;
            float belly = inner + (outer - inner) * 0.3f;
            c.moveTo(inner, y);
            c.curveTo(belly, y + 1.1f, belly, y + 1.1f, outer, y);
            c.curveTo(belly, y - 1.1f, belly, y - 1.1f, inner, y);
            c.closePath();
            c.fill();
        }
        c.setNonStrokingColor(print ? PRINT : RED);
        for (int side : new int[]{-1, 1}) {
            float x = center + side * 66.5f;
            c.moveTo(x, y + 2.6f);
            c.lineTo(x + 2.6f, y);
            c.lineTo(x, y - 2.6f);
            c.lineTo(x - 2.6f, y);
            c.closePath();
            c.fill();
        }
    }
}
