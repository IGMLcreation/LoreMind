package com.loremind.infrastructure.transfer.pdf;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * Texture de parchemin ORIGINALE, calculee (aucune image tierce) : nuages de bruit pour les
 * variations de teinte, aureoles discretes, grain du papier et bords assombris irreguliers.
 * Le germe est fixe : la texture est identique d'un export a l'autre. Elle est calculee une
 * seule fois par JVM (au premier export « Parchemin ») puis conservee en JPEG.
 */
final class PdfParchmentTexture {

    /** Proportions d'une page A (1 : racine de 2) ; environ 105 ppp sur un A4, 150 sur un A5. */
    static final int WIDTH = 868;
    static final int HEIGHT = 1228;
    private static final float JPEG_QUALITY = 0.8f;

    // Teintes (R, V, B) entre lesquelles la texture se promene.
    private static final double[] LIGHT = {250, 242, 221};
    private static final double[] DARK = {232, 216, 180};
    private static final double[] STAIN = {214, 190, 146};
    private static final double[] BURN = {168, 128, 82};

    private PdfParchmentTexture() {}

    /** JPEG de la texture, calcule au premier appel. */
    static byte[] jpeg() {
        return Holder.JPEG;
    }

    private static final class Holder {
        static final byte[] JPEG = encode(render());
    }

    static BufferedImage render() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        double ratio = HEIGHT / (double) WIDTH;
        for (int y = 0; y < HEIGHT; y++) {
            double v = y / (double) WIDTH; // meme echelle sur les deux axes : bruit non etire
            for (int x = 0; x < WIDTH; x++) {
                double u = x / (double) WIDTH;
                img.setRGB(x, y, pixel(u, v, ratio));
            }
        }
        return img;
    }

    private static int pixel(double u, double v, double ratio) {
        // 1. Grandes variations de teinte (nuages) et grain fin du papier.
        double cloud = fbm(u * 2.6, v * 2.6, 5, 11);
        double grain = fbm(u * 46, v * 46, 2, 23);
        double tone = clamp(0.5 + (cloud - 0.5) * 1.5 + (grain - 0.5) * 0.22);

        // 2. Aureoles : zones ou un bruit moyen depasse un seuil, avec un lisere plus marque.
        double blot = fbm(u * 5.2 + 31, v * 5.2 + 17, 4, 37);
        double stain = smooth(0.66, 0.8, blot) * 0.2 + bump(blot, 0.672, 0.018) * 0.1;

        // 3. Bords : distance au bord le plus proche, rendue irreguliere par le bruit.
        double distance = Math.min(Math.min(u, 1 - u), Math.min(v, ratio - v));
        double wobble = (fbm(u * 9 + 5, v * 9 + 3, 3, 53) - 0.5) * 0.07;
        double edge = 1 - smooth(0, 0.075, distance + wobble);
        edge = edge * edge * 0.46 + (1 - smooth(0, 0.3, distance)) * 0.1;

        int rgb = 0;
        for (int c = 0; c < 3; c++) {
            double value = LIGHT[c] + (DARK[c] - LIGHT[c]) * tone;
            value += (STAIN[c] - value) * stain;
            value += (BURN[c] - value) * clamp(edge);
            rgb = (rgb << 8) | (int) Math.round(clamp(value / 255) * 255);
        }
        return rgb;
    }

    private static byte[] encode(BufferedImage img) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(160_000);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
                writer.setOutput(stream);
                writer.write(null, new IIOImage(img, null, null), param);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Texture parchemin : encodage JPEG impossible", e);
        } finally {
            writer.dispose();
        }
    }

    // ----- Bruit de valeur (treillis hache, interpolation lissee) -----

    /** Bruit fractal dans [0, 1] : somme d'octaves de plus en plus fines et faibles. */
    static double fbm(double x, double y, int octaves, int seed) {
        double sum = 0, amplitude = 0.5, total = 0;
        for (int o = 0; o < octaves; o++) {
            sum += amplitude * noise(x, y, seed + o * 101);
            total += amplitude;
            x *= 2.03;
            y *= 2.03;
            amplitude *= 0.5;
        }
        return sum / total;
    }

    private static double noise(double x, double y, int seed) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        double fx = fade(x - xi), fy = fade(y - yi);
        double top = lerp(lattice(xi, yi, seed), lattice(xi + 1, yi, seed), fx);
        double bottom = lerp(lattice(xi, yi + 1, seed), lattice(xi + 1, yi + 1, seed), fx);
        return lerp(top, bottom, fy);
    }

    /** Valeur pseudo-aleatoire stable dans [0, 1] pour un noeud du treillis. */
    private static double lattice(int x, int y, int seed) {
        int h = x * 374761393 + y * 668265263 + seed * 1442695041;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (double) 0xFFFFFF;
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    /** 0 sous {@code from}, 1 au-dela de {@code to}, transition douce entre les deux. */
    static double smooth(double from, double to, double v) {
        double t = clamp((v - from) / (to - from));
        return t * t * (3 - 2 * t);
    }

    /** Bosse de hauteur 1 centree sur {@code center}, nulle au-dela de {@code width}. */
    private static double bump(double v, double center, double width) {
        double t = clamp(1 - Math.abs(v - center) / width);
        return t * t * (3 - 2 * t);
    }
}
