package com.loremind.infrastructure.transfer.pdf;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Random;

/**
 * Illustrations de DEMONSTRATION du livret d'apercu : dessinees ici, par le calcul (ciels en
 * degrade, cretes en bruit, silhouettes), sans aucune image tierce. Elles ne servent qu'a
 * juger la mise en page avec des images de formes variees (portrait, paysage, carre) ; elles
 * ne sont pas livrees avec l'application.
 */
final class PdfDemoArt {

    private PdfDemoArt() {}

    private enum Motif { TOWER, MARSH, TOWN, TAVERN, ALLEY, CRYPT, MILL, BUST, CREST, MAP }

    private record Spec(int w, int h, Motif motif, float hue) {}

    /** Image de chaque identifiant de la campagne de demonstration ; les autres : un buste. */
    private static final Map<String, Spec> SPECS = Map.ofEntries(
            Map.entry("img-401", new Spec(1000, 1414, Motif.TOWER, 0.60f)),   // couverture
            Map.entry("img-400", new Spec(1000, 1400, Motif.TOWER, 0.04f)),   // acte I (portrait : planche)
            Map.entry("img-402", new Spec(1500, 900, Motif.MARSH, 0.40f)),    // acte II (paysage : bandeau)
            Map.entry("img-403", new Spec(1500, 800, Motif.TOWN, 0.66f)),     // chapitre « La foire d'automne »
            Map.entry("img-404", new Spec(800, 1000, Motif.TAVERN, 0.07f)),   // scene de l'auberge (portrait)
            Map.entry("img-405", new Spec(1200, 800, Motif.ALLEY, 0.70f)),    // scene de l'embuscade (paysage)
            Map.entry("img-406", new Spec(900, 900, Motif.MARSH, 0.52f)),     // scene de la brume (carre)
            Map.entry("img-407", new Spec(800, 1100, Motif.CRYPT, 0.58f)),    // chapitre « La crypte du Guet »
            Map.entry("img-408", new Spec(1400, 800, Motif.MILL, 0.10f)),     // quete du vieux moulin
            Map.entry("img-413", new Spec(1500, 850, Motif.TOWN, 0.93f)),     // essai : fondue en fin de chapitre
            Map.entry("img-414", new Spec(1500, 950, Motif.TOWER, 0.57f)),    // essai : fondue en fin d'arc
            Map.entry("img-410", new Spec(600, 700, Motif.BUST, 0.02f)),
            Map.entry("img-411", new Spec(600, 700, Motif.BUST, 0.11f)),
            Map.entry("img-412", new Spec(600, 700, Motif.BUST, 0.72f)),
            Map.entry("img-420", new Spec(1200, 800, Motif.TOWN, 0.08f)),     // lore : vue de Valfroide
            Map.entry("img-421", new Spec(700, 800, Motif.CREST, 0.00f)),
            Map.entry("img-422", new Spec(700, 800, Motif.CREST, 0.38f)),
            Map.entry("map-500", new Spec(1200, 800, Motif.MAP, 0.62f)),
            Map.entry("map-501", new Spec(1200, 800, Motif.MAP, 0.12f)));

    static InputStream png(String key) throws IOException {
        Spec s = SPECS.getOrDefault(key, new Spec(600, 700, Motif.BUST, (Math.abs(key.hashCode()) % 100) / 100f));
        BufferedImage img = new BufferedImage(s.w(), s.h(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Random rnd = new Random(key.hashCode());
        switch (s.motif()) {
            case TOWER -> tower(g, s, rnd);
            case MARSH -> marsh(g, s, rnd);
            case TOWN -> town(g, s, rnd);
            case TAVERN -> tavern(g, s, rnd);
            case ALLEY -> alley(g, s, rnd);
            case CRYPT -> crypt(g, s, rnd);
            case MILL -> mill(g, s, rnd);
            case BUST -> bust(g, s, rnd);
            case CREST -> crest(g, s);
            case MAP -> map(g, s, rnd);
        }
        g.dispose();
        if (s.motif() != Motif.CREST) grain(img, rnd);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return new ByteArrayInputStream(out.toByteArray());
    }

    // ----- Motifs -----

    private static void tower(Graphics2D g, Spec s, Random rnd) {
        int w = s.w(), h = s.h();
        sky(g, s, 0.55f, 0.16f, 0.62f, 0.85f);
        glow(g, w * 0.72f, h * 0.2f, w * 0.34f, hsb(s.hue() + 0.08f, 0.25f, 1f), 150);
        g.setColor(hsb(s.hue() + 0.1f, 0.12f, 0.97f));
        g.fill(new Ellipse2D.Float(w * 0.66f, h * 0.15f, w * 0.12f, w * 0.12f));
        ridge(g, s, rnd, 0.58f, 0.10f, hsb(s.hue(), 0.35f, 0.42f));
        ridge(g, s, rnd, 0.68f, 0.08f, hsb(s.hue(), 0.4f, 0.30f));
        // La tour : fut effile, creneaux, une fenetre eclairee.
        g.setColor(hsb(s.hue(), 0.45f, 0.10f));
        int cx = (int) (w * 0.36), base = (int) (h * 0.82), top = (int) (h * 0.2);
        g.fill(new Polygon(new int[]{cx - w / 12, cx - w / 20, cx + w / 20, cx + w / 12},
                new int[]{base, top, top, base}, 4));
        for (int i = -2; i <= 2; i++) g.fillRect(cx + i * w / 44 - w / 110, top - h / 50, w / 60, h / 50);
        g.fill(new Polygon(new int[]{cx - w / 16, cx, cx + w / 16}, new int[]{top - h / 60, top - h / 9, top - h / 60}, 3));
        glow(g, cx, h * 0.36f, w * 0.06f, new Color(255, 190, 90), 230);
        g.setColor(new Color(255, 214, 140));
        g.fillRect(cx - w / 120, (int) (h * 0.345), w / 60, h / 34);
        ridge(g, s, rnd, 0.82f, 0.05f, hsb(s.hue(), 0.4f, 0.14f));
        fog(g, s, 0.7f, 60);
    }

    private static void marsh(Graphics2D g, Spec s, Random rnd) {
        int w = s.w(), h = s.h();
        sky(g, s, 0.2f, 0.78f, 0.3f, 0.5f);
        glow(g, w * 0.5f, h * 0.38f, w * 0.4f, hsb(s.hue(), 0.1f, 1f), 120);
        ridge(g, s, rnd, 0.5f, 0.05f, hsb(s.hue(), 0.25f, 0.5f));
        g.setPaint(new GradientPaint(0, h * 0.55f, hsb(s.hue(), 0.3f, 0.45f), 0, h, hsb(s.hue(), 0.4f, 0.16f)));
        g.fillRect(0, (int) (h * 0.55), w, h);
        g.setColor(hsb(s.hue(), 0.4f, 0.12f));
        for (int i = 0; i < 7; i++) {   // arbres morts
            int x = (int) (w * (0.06 + 0.14 * i + rnd.nextDouble() * 0.05)), y = (int) (h * (0.5 + rnd.nextDouble() * 0.12));
            int th = (int) (h * (0.18 + rnd.nextDouble() * 0.22));
            g.setStroke(new BasicStroke(w / 150f));
            g.drawLine(x, y + th / 3, x, y - th);
            g.setStroke(new BasicStroke(w / 320f));
            for (int k = 1; k <= 4; k++) {
                int by = y - th * k / 5, dx = (int) ((rnd.nextBoolean() ? 1 : -1) * th * 0.22);
                g.drawLine(x, by, x + dx, by - th / 7);
            }
        }
        for (int i = 0; i < 4; i++) fog(g, s, 0.5f + i * 0.1f, 55);
    }

    private static void town(Graphics2D g, Spec s, Random rnd) {
        int w = s.w(), h = s.h();
        sky(g, s, 0.6f, 0.2f, 0.45f, 0.75f);
        ridge(g, s, rnd, 0.45f, 0.07f, hsb(s.hue(), 0.35f, 0.3f));
        // Toits en enfilade, fenetres et lampions.
        for (int row = 0; row < 3; row++) {
            int y0 = (int) (h * (0.52 + row * 0.13));
            g.setColor(hsb(s.hue(), 0.4f, 0.2f - row * 0.05f));
            int x = -rnd.nextInt(w / 12);
            while (x < w) {
                int bw = w / 12 + rnd.nextInt(w / 10), bh = (int) (h * (0.1 + rnd.nextDouble() * 0.12));
                g.fillRect(x, y0 - bh, bw, h);
                g.fill(new Polygon(new int[]{x - bw / 10, x + bw / 2, x + bw + bw / 10}, new int[]{y0 - bh, y0 - bh - bw / 2, y0 - bh}, 3));
                x += bw + rnd.nextInt(w / 40);
            }
            for (int i = 0; i < 26; i++) {
                int lx = rnd.nextInt(w), ly = y0 - rnd.nextInt((int) (h * 0.09)) + (int) (h * 0.03);
                glow(g, lx, ly, w / 55f, new Color(255, 196, 96), 150);
                g.setColor(new Color(255, 222, 150));
                g.fillRect(lx - w / 400, ly - w / 300, w / 200, w / 150);
                g.setColor(hsb(s.hue(), 0.4f, 0.2f - row * 0.05f));
            }
        }
    }

    private static void tavern(Graphics2D g, Spec s, Random rnd) {
        int w = s.w(), h = s.h();
        g.setPaint(new GradientPaint(0, 0, hsb(s.hue(), 0.6f, 0.2f), 0, h, hsb(s.hue(), 0.7f, 0.1f)));
        g.fillRect(0, 0, w, h);
        glow(g, w * 0.5f, h * 0.62f, w * 0.75f, new Color(255, 150, 60), 210);   // l'atre
        g.setColor(hsb(s.hue(), 0.6f, 0.08f));
        for (int i = 0; i < 4; i++) g.fillRect(0, (int) (h * (0.04 + i * 0.07)), w, h / 60);   // poutres
        g.fillRect((int) (w * 0.1), 0, w / 28, h);
        g.fillRect((int) (w * 0.86), 0, w / 28, h);
        // Cheminee et flammes.
        g.fill(new Polygon(new int[]{(int) (w * 0.3), (int) (w * 0.36), (int) (w * 0.64), (int) (w * 0.7)},
                new int[]{(int) (h * 0.78), (int) (h * 0.44), (int) (h * 0.44), (int) (h * 0.78)}, 4));
        glow(g, w * 0.5f, h * 0.68f, w * 0.16f, new Color(255, 214, 120), 255);
        // Tablee en ombres chinoises.
        g.fillRect(0, (int) (h * 0.84), w, h);
        for (int i = 0; i < 5; i++) {
            float x = w * (0.12f + i * 0.19f + rnd.nextFloat() * 0.03f), y = h * 0.8f;
            g.fill(new Ellipse2D.Float(x - w * 0.045f, y - h * 0.12f, w * 0.09f, w * 0.09f));
            g.fill(new Ellipse2D.Float(x - w * 0.085f, y - h * 0.045f, w * 0.17f, h * 0.2f));
        }
    }

    private static void alley(Graphics2D g, Spec s, Random rnd) {
        int w = s.w(), h = s.h();
        sky(g, s, 0.65f, 0.14f, 0.5f, 0.35f);
        glow(g, w * 0.5f, h * 0.3f, w * 0.3f, hsb(s.hue() + 0.05f, 0.2f, 1f), 110);
        g.setColor(hsb(s.hue(), 0.5f, 0.09f));   // murs en perspective
        g.fill(new Polygon(new int[]{0, (int) (w * 0.34), (int) (w * 0.34), 0}, new int[]{0, (int) (h * 0.12), (int) (h * 0.8), h}, 4));
        g.fill(new Polygon(new int[]{w, (int) (w * 0.66), (int) (w * 0.66), w}, new int[]{0, (int) (h * 0.12), (int) (h * 0.8), h}, 4));
        g.setPaint(new GradientPaint(0, h * 0.75f, hsb(s.hue(), 0.4f, 0.22f), 0, h, hsb(s.hue(), 0.5f, 0.06f)));
        g.fill(new Polygon(new int[]{(int) (w * 0.34), (int) (w * 0.66), w, 0}, new int[]{(int) (h * 0.8), (int) (h * 0.8), h, h}, 4));
        g.setColor(hsb(s.hue(), 0.5f, 0.04f));   // trois silhouettes
        for (int i = 0; i < 3; i++) {
            float x = w * (0.4f + i * 0.1f), y = h * (0.8f + (i == 1 ? 0.05f : 0)), u = h * (i == 1 ? 0.36f : 0.3f);
            g.fill(new Ellipse2D.Float(x - u * 0.09f, y - u, u * 0.18f, u * 0.2f));
            g.fill(new Polygon(new int[]{(int) (x - u * 0.2f), (int) x, (int) (x + u * 0.2f)},
                    new int[]{(int) y, (int) (y - u * 0.86f), (int) y}, 3));
        }
        fog(g, s, 0.82f, 50);
    }

    private static void crypt(Graphics2D g, Spec s, Random rnd) {
        int w = s.w(), h = s.h();
        g.setPaint(new GradientPaint(0, 0, hsb(s.hue(), 0.3f, 0.2f), 0, h, hsb(s.hue(), 0.4f, 0.07f)));
        g.fillRect(0, 0, w, h);
        for (int i = 0; i < 90; i++) {   // appareil de pierre
            g.setColor(hsb(s.hue(), 0.25f, 0.12f + rnd.nextFloat() * 0.1f));
            int bw = w / 7, bh = h / 16, row = rnd.nextInt(16), col = rnd.nextInt(8);
            g.fillRect(col * bw - (row % 2) * bw / 2 + 3, row * bh + 3, bw - 6, bh - 6);
        }
        // Porte en arc, lueur froide du sceau.
        Path2D arch = new Path2D.Float();
        arch.moveTo(w * 0.28, h * 0.92);
        arch.lineTo(w * 0.28, h * 0.45);
        arch.curveTo(w * 0.28, h * 0.2, w * 0.72, h * 0.2, w * 0.72, h * 0.45);
        arch.lineTo(w * 0.72, h * 0.92);
        arch.closePath();
        g.setColor(hsb(s.hue(), 0.6f, 0.04f));
        g.fill(arch);
        g.setClip(arch);
        glow(g, w * 0.5f, h * 0.62f, w * 0.34f, hsb(s.hue() - 0.05f, 0.5f, 1f), 230);
        g.setColor(hsb(s.hue() - 0.05f, 0.2f, 1f));
        g.setStroke(new BasicStroke(w / 130f));
        g.draw(new Ellipse2D.Float(w * 0.43f, h * 0.57f, w * 0.14f, w * 0.14f));
        g.setClip(null);
        g.setColor(hsb(s.hue(), 0.4f, 0.05f));
        g.fillRect(0, (int) (h * 0.92), w, h);
    }

    private static void mill(Graphics2D g, Spec s, Random rnd) {
        int w = s.w(), h = s.h();
        sky(g, s, 0.3f, 0.95f, 0.55f, 0.6f);
        glow(g, w * 0.2f, h * 0.55f, w * 0.4f, new Color(255, 200, 130), 170);
        ridge(g, s, rnd, 0.62f, 0.06f, hsb(s.hue() + 0.2f, 0.3f, 0.3f));
        ridge(g, s, rnd, 0.76f, 0.05f, hsb(s.hue() + 0.2f, 0.35f, 0.16f));
        g.setColor(hsb(s.hue() + 0.2f, 0.4f, 0.08f));
        int cx = (int) (w * 0.62), top = (int) (h * 0.3), base = (int) (h * 0.76);
        g.fill(new Polygon(new int[]{cx - w / 22, cx - w / 34, cx + w / 34, cx + w / 22}, new int[]{base, top, top, base}, 4));
        g.fill(new Polygon(new int[]{cx - w / 28, cx, cx + w / 28}, new int[]{top, top - h / 12, top}, 3));
        g.setStroke(new BasicStroke(w / 110f));
        for (int i = 0; i < 4; i++) {   // ailes
            double a = Math.PI / 5 + i * Math.PI / 2;
            g.drawLine(cx, top, (int) (cx + Math.cos(a) * h * 0.26), (int) (top + Math.sin(a) * h * 0.26));
        }
    }

    private static void bust(Graphics2D g, Spec s, Random rnd) {
        int w = s.w(), h = s.h();
        g.setPaint(new RadialGradientPaint(w * 0.5f, h * 0.4f, h * 0.75f, new float[]{0f, 1f},
                new Color[]{hsb(s.hue(), 0.35f, 0.62f), hsb(s.hue(), 0.55f, 0.14f)}));
        g.fillRect(0, 0, w, h);
        // Epaules, capuche, visage dans l'ombre.
        g.setColor(hsb(s.hue(), 0.5f, 0.12f));
        g.fill(new Ellipse2D.Float(w * 0.08f, h * 0.62f, w * 0.84f, h * 0.9f));
        Path2D hood = new Path2D.Float();
        hood.moveTo(w * 0.28, h * 0.72);
        hood.curveTo(w * 0.2, h * 0.3, w * 0.4, h * 0.12, w * 0.5, h * 0.12);
        hood.curveTo(w * 0.6, h * 0.12, w * 0.8, h * 0.3, w * 0.72, h * 0.72);
        hood.closePath();
        g.fill(hood);
        g.setColor(hsb(s.hue() + 0.05f, 0.3f, 0.5f + rnd.nextFloat() * 0.15f));
        g.fill(new Ellipse2D.Float(w * 0.37f, h * 0.27f, w * 0.26f, h * 0.33f));
        g.setColor(hsb(s.hue(), 0.5f, 0.1f));
        g.fill(new Ellipse2D.Float(w * 0.37f, h * 0.2f, w * 0.26f, h * 0.2f));
    }

    private static void crest(Graphics2D g, Spec s) {
        int w = s.w(), h = s.h();
        g.setColor(new Color(0xf3ead2));
        g.fillRect(0, 0, w, h);
        Path2D shield = new Path2D.Float();
        shield.moveTo(w * 0.16, h * 0.1);
        shield.lineTo(w * 0.84, h * 0.1);
        shield.lineTo(w * 0.84, h * 0.5);
        shield.curveTo(w * 0.84, h * 0.76, w * 0.6, h * 0.86, w * 0.5, h * 0.93);
        shield.curveTo(w * 0.4, h * 0.86, w * 0.16, h * 0.76, w * 0.16, h * 0.5);
        shield.closePath();
        g.setColor(hsb(s.hue(), 0.7f, 0.45f));
        g.fill(shield);
        g.setClip(shield);
        g.setColor(new Color(0xd9b866));
        g.fill(new Polygon(new int[]{0, w / 6, w, w - w / 6}, new int[]{h, h, 0, 0}, 4));   // bande
        g.setClip(null);
        g.setColor(new Color(0x3a2a16));
        g.setStroke(new BasicStroke(w / 60f));
        g.draw(shield);
        g.setColor(new Color(0x1c1410));
        g.fill(new Ellipse2D.Float(w * 0.41f, h * 0.36f, w * 0.18f, w * 0.18f));
    }

    private static void map(Graphics2D g, Spec s, Random rnd) {
        int w = s.w(), h = s.h(), cell = 60;
        g.setColor(hsb(s.hue(), 0.25f, 0.22f));
        g.fillRect(0, 0, w, h);
        for (int x = 0; x < w; x += cell) {
            for (int y = 0; y < h; y += cell) {
                boolean floor = x > cell && x < w - 2 * cell && y > cell && y < h - 2 * cell
                        && !(x > w * 0.4 && x < w * 0.52 && y < h * 0.55);
                g.setColor(floor ? hsb(s.hue(), 0.18f, 0.5f + rnd.nextFloat() * 0.1f) : hsb(s.hue(), 0.3f, 0.16f + rnd.nextFloat() * 0.05f));
                g.fillRect(x, y, cell, cell);
            }
        }
        g.setColor(new Color(255, 255, 255, 60));
        for (int x = 0; x < w; x += cell) g.drawLine(x, 0, x, h);
        for (int y = 0; y < h; y += cell) g.drawLine(0, y, w, y);
    }

    // ----- Briques -----

    private static Color hsb(float h, float s, float b) {
        return Color.getHSBColor(h - (float) Math.floor(h), Math.max(0, Math.min(1, s)), Math.max(0, Math.min(1, b)));
    }

    /** Ciel en degrade : teinte du haut (decalee), saturations, luminosites haut et horizon. */
    private static void sky(Graphics2D g, Spec s, float satTop, float hueShift, float brightTop, float brightLow) {
        g.setPaint(new GradientPaint(0, 0, hsb(s.hue() + hueShift * 0.2f, satTop, brightTop * 0.5f),
                0, s.h() * 0.8f, hsb(s.hue() + hueShift, satTop * 0.6f, brightLow)));
        g.fillRect(0, 0, s.w(), s.h());
    }

    private static void glow(Graphics2D g, float x, float y, float r, Color c, int alpha) {
        g.setPaint(new RadialGradientPaint(x, y, r, new float[]{0f, 1f},
                new Color[]{new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha), new Color(c.getRed(), c.getGreen(), c.getBlue(), 0)}));
        g.fill(new Ellipse2D.Float(x - r, y - r, 2 * r, 2 * r));
    }

    /** Crete de collines : marche aleatoire lissee autour d'une hauteur, remplie jusqu'en bas. */
    private static void ridge(Graphics2D g, Spec s, Random rnd, float level, float amp, Color c) {
        Path2D p = new Path2D.Float();
        p.moveTo(0, s.h());
        double y = s.h() * level, v = 0;
        for (int x = 0; x <= s.w(); x += Math.max(4, s.w() / 120)) {
            v = v * 0.86 + (rnd.nextDouble() - 0.5) * s.h() * amp * 0.5;
            y += v * 0.3 + (s.h() * level - y) * 0.05;
            p.lineTo(x, y);
        }
        p.lineTo(s.w(), s.h());
        p.closePath();
        g.setColor(c);
        g.fill(p);
    }

    private static void fog(Graphics2D g, Spec s, float level, int alpha) {
        g.setPaint(new GradientPaint(0, s.h() * (level - 0.08f), new Color(230, 230, 235, 0),
                0, s.h() * level, new Color(230, 230, 235, alpha), true));
        g.fillRect(0, (int) (s.h() * (level - 0.08f)), s.w(), (int) (s.h() * 0.16f));
    }

    /** Leger grain : evite l'aplat numerique, comme une image peinte puis compressee. */
    private static void grain(BufferedImage img, Random rnd) {
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int rgb = img.getRGB(x, y), d = rnd.nextInt(7) - 3;
                int r = clamp(((rgb >> 16) & 0xff) + d), gr = clamp(((rgb >> 8) & 0xff) + d), b = clamp((rgb & 0xff) + d);
                img.setRGB(x, y, (r << 16) | (gr << 8) | b);
            }
        }
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
