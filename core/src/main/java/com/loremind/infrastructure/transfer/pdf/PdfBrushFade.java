package com.loremind.infrastructure.transfer.pdf;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import java.awt.image.BufferedImage;
import java.io.IOException;

import static com.loremind.infrastructure.transfer.pdf.PdfParchmentTexture.clamp;
import static com.loremind.infrastructure.transfer.pdf.PdfParchmentTexture.fbm;
import static com.loremind.infrastructure.transfer.pdf.PdfParchmentTexture.smooth;

/**
 * Illustration « fondue » dans la page (theme Parchemin) : une image rectangulaire ordinaire
 * dont un bord, irregulier comme un coup de pinceau ou un lavis d'aquarelle, se perd dans le
 * parchemin. Le bord est un MASQUE de transparence calcule ici (bruit, aucune image tierce) :
 * l'auteur fournit l'image, l'application fabrique le bord.
 * <p>
 * Dans le PDF : l'image en JPEG, son masque en niveaux de gris (compression sans perte, demi
 * resolution) attache comme {@code SMask} — transparence PDF 1.4, lue par tous les lecteurs
 * courants.
 */
final class PdfBrushFade {

    /**
     * Bord(s) de l'image qui se fondent dans la page : le haut (image de bas de page), le bas
     * (bandeau d'ouverture), ou le haut et la gauche (image logee dans le coin inferieur droit).
     */
    enum Edge { TOP, BOTTOM, TOP_LEFT }

    /** Part de la hauteur de l'image occupee par le bord irregulier. */
    static final double FADE_ZONE = 0.34;
    private static final float JPEG_QUALITY = 0.8f;

    private PdfBrushFade() {}

    /** Image prete a dessiner : couleurs en JPEG, bord fondu en masque de transparence. */
    static PDImageXObject image(PDDocument document, BufferedImage rgb, Edge edge, int seed) throws IOException {
        PDImageXObject image = JPEGFactory.createFromImage(document, rgb, JPEG_QUALITY);
        BufferedImage mask = mask(Math.max(2, rgb.getWidth() / 2), Math.max(2, rgb.getHeight() / 2), edge, seed);
        image.getCOSObject().setItem(COSName.SMASK, LosslessFactory.createFromImage(document, mask));
        return image;
    }

    /**
     * Masque (blanc = image opaque, noir = page visible). Trois couches, du coeur vers le bord :
     * l'image pleine ; un trait de pinceau a la frange dechiquetee (poils secs) ; un lavis
     * translucide plus large, aux contours mous.
     */
    static BufferedImage mask(int width, int height, Edge edge, int seed) {
        BufferedImage mask = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        double zone = height * FADE_ZONE;
        // Bord horizontal (haut ou bas) : une ligne de trait et une ligne de lavis par colonne de pixels.
        double[][] across = strokeLines(width, zone, seed);
        // Bord gauche eventuel : memes lignes, le long de la hauteur, sur une zone plus etroite.
        double sideZone = width * FADE_ZONE * 0.8;
        double[][] along = edge == Edge.TOP_LEFT ? strokeLines(height, sideZone, seed + 211) : null;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                // Distance au bord fondu, 0 sur ce bord.
                double d = edge == Edge.BOTTOM ? height - 1 - y : y;
                double alpha = alpha(d, x / (double) width, zone, across[0][x], across[1][x], width, seed);
                if (along != null) {
                    alpha = Math.min(alpha, alpha(x, y / (double) height, sideZone, along[0][y], along[1][y], height, seed + 211));
                }
                mask.getRaster().setSample(x, y, 0, (int) Math.round(clamp(alpha) * 255));
            }
        }
        return mask;
    }

    /** Pour chaque point le long du bord : position du trait de pinceau [0] et du lavis [1]. */
    private static double[][] strokeLines(int length, double zone, int seed) {
        double[][] lines = new double[2][length];
        for (int i = 0; i < length; i++) {
            double u = i / (double) length;
            // Trait : grande ondulation lente + dents fines des poils du pinceau.
            double wave = fbm(u * 3.1 + 7, seed * 0.37, 3, seed);
            double bristle = fbm(u * 46, seed * 1.3 + 2, 2, seed + 17);
            lines[0][i] = zone * (0.44 + 0.34 * (wave - 0.5) * 2 + 0.15 * bristle * bristle);
            // Lavis : deborde le trait vers l'exterieur, sur une ligne plus calme.
            lines[1][i] = lines[0][i] - zone * (0.16 + 0.22 * fbm(u * 5.3 + 3, seed * 0.71 + 5, 3, seed + 41));
        }
        return lines;
    }

    /** Opacite a la distance {@code d} du bord, au point {@code u} (0 a 1) le long de ce bord. */
    private static double alpha(double d, double u, double zone, double stroke, double wash, int length, int seed) {
        double grain = fbm(u * 38, d / length * 38, 3, seed + 73);
        double core = smooth(stroke - zone * 0.09, stroke + zone * 0.13, d + (grain - 0.5) * zone * 0.16);
        double veil = smooth(wash - zone * 0.1, wash + zone * 0.16, d + (grain - 0.5) * zone * 0.2) * (0.3 + 0.25 * grain);
        // Rien au ras du bord : la page reste intacte la ou le texte s'arrete.
        return Math.max(core, veil) * smooth(0, zone * 0.08, d);
    }
}
