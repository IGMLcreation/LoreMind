package com.loremind.infrastructure.transfer.pdf;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.loremind.infrastructure.transfer.pdf.PdfHtml.DIV_CLOSE;
import static com.loremind.infrastructure.transfer.pdf.PdfHtml.esc;
import static com.loremind.infrastructure.transfer.pdf.PdfHtml.notBlank;

/**
 * Illustrations du theme « Parchemin » : cadre dessine, legende, planche pleine page, bandeau
 * d'ouverture, image habillee par le texte, rangee d'images. Sans etat ; le rendu (CSS) est
 * dans export-parchment.css.
 * <p>
 * Trois contraintes du moteur (openhtmltopdf) dictent la forme du HTML, toutes mesurees :
 * <ul>
 *   <li>une image flottante qui tombe en bas de colonne ou de page est COUPEE en deux, et un
 *   encadre qui la suit la chevauche : elle n'est donc posee que dans un bloc insecable
 *   ({@code figure-lead}) qui contient aussi le texte qui l'habille — bloc que le moteur
 *   deplace entier ;</li>
 *   <li>une image plus haute que sa page deborde sur les pages voisines ({@code overflow:
 *   hidden} ne rogne pas d'une page a l'autre) : la planche pleine page recoit une image deja
 *   recadree au format de la page (cf. {@link PdfImageEncoder.Spec#cropped}) ;</li>
 *   <li>une image ne peut pas s'etendre sur deux colonnes ({@code column-span} inconnu) et les
 *   colonnes ne sont pas equilibrees : un bandeau pleine largeur sort du flux en colonnes et
 *   commence en haut de page.</li>
 * </ul>
 */
final class PdfFigures {

    /** Cadre : filet (1pt) et marge (2pt) de chaque cote, plus le filet de l'image (0,6pt). */
    private static final double FRAME_CM = 0.26;
    private static final double CAPTION_CM = 0.45;
    /** Une planche est un cheveu moins haute que sa page : a hauteur egale, l'arrondi du moteur la fait deborder. */
    static final double PLATE_SLACK_CM = 0.03;
    /** Quatre coins du cadre (petits carres pleins poses sur les angles). */
    private static final String CORNERS = "<div class=\"fc tl\"></div><div class=\"fc tr\"></div>"
            + "<div class=\"fc bl\"></div><div class=\"fc br\"></div>";
    /** Largeur moyenne d'un caractere du texte courant, en cadratins (mesuree sur le livret de demonstration). */
    private static final double CHAR_EM = 0.42;
    private static final double LINE_EM = 1.3;

    private PdfFigures() {}

    /** Longueur CSS au dixieme de millimetre (les cadres ne tolerent pas l'arrondi au millimetre). */
    static String len(double cm) {
        return String.format(Locale.ROOT, "%.2fcm", cm);
    }

    /** Hauteur occupee par une image encadree de {@code widthCm} de large, legende comprise. */
    static double height(PdfImage img, double widthCm, boolean caption) {
        return (widthCm - FRAME_CM) * img.h() / img.w() + FRAME_CM + (caption ? CAPTION_CM : 0);
    }

    /** Plus grande largeur (cadre compris) tenant dans {@code maxWidthCm} sans depasser {@code maxHeightCm}. */
    static double fit(PdfImage img, double maxWidthCm, double maxHeightCm) {
        return Math.min(maxWidthCm, (maxHeightCm - FRAME_CM) * img.w() / img.h() + FRAME_CM);
    }

    /**
     * Image encadree, avec legende eventuelle. {@code cssClass} : {@code center} (seule sur sa
     * ligne) ou {@code wrap} (flottante a droite, a n'utiliser que dans un {@code figure-lead}).
     */
    static String figure(PdfImage img, double widthCm, String caption, String cssClass) {
        StringBuilder b = new StringBuilder(img.uri().length() + 256);
        b.append("<div class=\"figure ").append(cssClass).append("\" style=\"width:").append(len(widthCm)).append("\">");
        frame(b, img, widthCm);
        if (notBlank(caption)) b.append("<div class=\"caption\">").append(esc(caption.trim())).append(DIV_CLOSE);
        return b.append(DIV_CLOSE).toString();
    }

    private static void frame(StringBuilder b, PdfImage img, double widthCm) {
        b.append("<div class=\"frame\"><img style=\"width:").append(len(widthCm - FRAME_CM))
                .append("\" src=\"").append(img.uri()).append("\"/>").append(CORNERS).append(DIV_CLOSE);
    }

    /**
     * Planche pleine page, a fond perdu (page nommee {@code plate}, sans marges). L'image doit
     * avoir ete recadree au rapport de la page ; la hauteur est un cheveu sous celle de la page
     * pour ne jamais deborder sur la suivante.
     */
    static String plate(PdfImage img, PdfExportOptions.PageFormat format, String caption) {
        StringBuilder b = new StringBuilder(img.uri().length() + 256);
        b.append("<div class=\"plate\"><img style=\"width:").append(len(format.widthCm))
                .append(";height:").append(len(format.heightCm - PLATE_SLACK_CM))
                .append("\" src=\"").append(img.uri()).append("\"/>");
        if (notBlank(caption)) b.append("<div class=\"caption\">").append(esc(caption.trim())).append(DIV_CLOSE);
        return b.append(DIV_CLOSE).toString();
    }

    /** Rapport hauteur/largeur d'une image qui supporte la pleine page sans perdre l'essentiel au recadrage. */
    static boolean plateShaped(PdfImage img, PdfExportOptions.PageFormat format) {
        double image = (double) img.h() / img.w();
        double page = format.heightCm / format.widthCm;
        return image >= page * 0.82 && image <= page * 1.25;
    }

    /**
     * Bandeau d'ouverture, hors du flux en colonnes : image centree sur toute la largeur utile,
     * hauteur bornee. {@code fresh} : commence une nouvelle page (rien au-dessus qu'un titre
     * sinon, auquel cas le bandeau le suit).
     */
    static String banner(PdfImage img, double pageWidthCm, double maxHeightCm, String caption, boolean fresh) {
        double width = fit(img, pageWidthCm, maxHeightCm - (notBlank(caption) ? CAPTION_CM : 0));
        return "<div class=\"opener" + (fresh ? " fresh" : "") + "\">" + figure(img, width, caption, "center") + DIV_CLOSE;
    }

    /** Saut de page hors colonnes (un titre d'arc seul doit rejoindre l'ouverture de son premier chapitre). */
    static final String PAGE_BREAK = "<div class=\"opener-break\"></div>";

    /**
     * Rangee d'images de meme hauteur (champ IMAGE a plusieurs images), legende commune dessous.
     * Trois par rangee au plus ; un tableau, seule disposition cote a cote fiable ici.
     */
    static String gallery(List<PdfImage> images, double maxWidthCm, double maxHeightCm, String caption) {
        StringBuilder b = new StringBuilder("<div class=\"gallery\">");
        for (int start = 0; start < images.size(); start += 3) {
            List<PdfImage> row = images.subList(start, Math.min(images.size(), start + 3));
            double gaps = 0.3 * row.size();
            double ratios = 0;
            for (PdfImage img : row) ratios += (double) img.w() / img.h();
            // Hauteur commune : la rangee entiere tient dans la largeur disponible.
            double h = Math.min(maxHeightCm, (maxWidthCm - gaps - FRAME_CM * row.size()) / ratios);
            b.append("<table class=\"gallery-row\"><tr>");
            for (PdfImage img : row) {
                double w = h * img.w() / img.h() + FRAME_CM;
                b.append("<td>").append(figure(img, w, null, "center")).append("</td>");
            }
            b.append("</tr></table>");
        }
        if (notBlank(caption)) b.append("<div class=\"caption\">").append(esc(caption.trim())).append(DIV_CLOSE);
        return b.append(DIV_CLOSE).toString();
    }

    // ====================================================================== Colonnes equilibrees

    /**
     * Repartit une suite de blocs (champs, encadres) sur deux colonnes de hauteur voisine, dans
     * un tableau : le moteur remplit ses colonnes l'une apres l'autre sans les equilibrer. La
     * hauteur de chaque bloc est estimee d'apres la longueur de son texte. Null si le fragment
     * ne s'y prete pas : un seul bloc, une image, ou un texte trop long pour tenir sur une page
     * (une ligne de tableau ne se coupe pas proprement).
     */
    static String balanced(String html, Measure m) {
        if (html.contains("<img")) return null;
        List<String> blocks = topLevelBlocks(html);
        if (blocks.size() < 2) return null;
        double[] heights = new double[blocks.size()];
        double total = 0;
        for (int i = 0; i < heights.length; i++) {
            String block = blocks.get(i);
            int chars = block.replaceAll("<[^>]*>", "").length();
            heights[i] = Math.ceil(chars / m.charsPerLine(m.columnCm())) * m.lineCm() + 0.2
                    + (block.startsWith("<div class=\"box") ? 0.75 : 0);
            total += heights[i];
        }
        if (total / 2 > m.textHeightCm() * 0.5) return null;
        // Coupure qui rapproche le plus les deux hauteurs, la colonne de gauche au moins aussi haute.
        int split = 1;
        double left = 0, best = Double.MAX_VALUE;
        for (int i = 0; i < heights.length - 1; i++) {
            left += heights[i];
            double gap = Math.abs(2 * left - total) + (2 * left < total ? 0.5 : 0);
            if (gap < best) {
                best = gap;
                split = i + 1;
            }
        }
        return "<table class=\"balanced\"><tr><td class=\"bl\">" + String.join("", blocks.subList(0, split))
                + "</td><td class=\"br\">" + String.join("", blocks.subList(split, blocks.size())) + "</td></tr></table>";
    }

    /** Elements de premier niveau d'un fragment XHTML bien forme (tel que l'ecrit PdfHtml). */
    private static List<String> topLevelBlocks(String html) {
        List<String> blocks = new ArrayList<>();
        int depth = 0, start = 0, i = 0;
        while (i < html.length()) {
            int lt = html.indexOf('<', i);
            if (lt < 0) break;
            int gt = html.indexOf('>', lt);
            if (gt < 0) break;
            boolean close = html.charAt(lt + 1) == '/';
            boolean selfClosed = html.charAt(gt - 1) == '/';
            if (close) depth--;
            else if (!selfClosed) depth++;
            i = gt + 1;
            if (depth == 0) {
                blocks.add(html.substring(start, i));
                start = i;
            }
        }
        if (start < html.length() && !html.substring(start).isBlank()) blocks.add(html.substring(start));
        return blocks;
    }

    // ====================================================================== Image habillee

    /**
     * Bloc insecable « image flottante + debut du texte ». Ouvert par {@link #open}, il se
     * referme de lui-meme ({@link #after}) quand le texte ecrit couvre la hauteur de l'image.
     */
    static final class Lead {
        /** Aucune image habillee : toutes les operations sont sans effet. */
        static final Lead NONE = new Lead(null, null, 0);

        private final StringBuilder body;
        private final String figureHtml;
        private int toWrap;
        private boolean open;

        private Lead(StringBuilder body, String figureHtml, int toWrap) {
            this.body = body;
            this.figureHtml = figureHtml;
            this.toWrap = toWrap;
        }

        boolean used() {
            return figureHtml != null;
        }

        /** Ouvre le bloc (avant le titre, qui ne doit pas se separer de la suite). */
        void open() {
            if (!used()) return;
            body.append("<div class=\"figure-lead\">");
            open = true;
        }

        /** Pose l'image (apres le titre, avant le texte qui l'habille). */
        void figure() {
            if (used()) body.append(figureHtml);
        }

        /** Ce texte vient d'etre ecrit dans le bloc : il se referme quand l'image est couverte. */
        void after(String text) {
            if (!open || !notBlank(text)) return;
            toWrap -= text.length();
            if (toWrap <= 0) close();
        }

        void close() {
            if (!open) return;
            body.append(DIV_CLOSE);
            open = false;
        }
    }

    /** Geometrie du texte autour d'une image : largeur de colonne, hauteur utile de page, corps. */
    record Measure(double columnCm, double textHeightCm, double bodyPt, boolean columns) {
        double emCm() {
            return bodyPt * 2.54 / 72;
        }

        /** Nombre de caracteres d'une ligne de {@code widthCm}. */
        double charsPerLine(double widthCm) {
            return widthCm / (CHAR_EM * emCm());
        }

        double lineCm() {
            return LINE_EM * emCm();
        }
    }

    /**
     * Image habillee par le texte, si le format s'y prete ; sinon {@link Lead#NONE} (l'image
     * garde alors sa place habituelle, sur la largeur de la colonne).
     * <ul>
     *   <li>en deux colonnes, seule une image en hauteur ou carree flotte (une image en paysage
     *   y serait une vignette) ;</li>
     *   <li>les textes qui suivent doivent couvrir la hauteur de l'image — sinon un blanc
     *   resterait a cote d'elle ;</li>
     *   <li>le bloc, insecable, ne depasse pas la moitie de la page.</li>
     * </ul>
     *
     * @param texts textes qui suivront l'image, dans l'ordre (les vides sont ignores)
     */
    static Lead lead(StringBuilder body, PdfImage img, String caption, Measure m, List<String> texts) {
        if (img == null) return Lead.NONE;
        boolean wide = (double) img.w() / img.h() > 1.2;
        if (m.columns() && wide) return Lead.NONE;
        // Part de la colonne ; plafonnee, pour une fiche ou une page de lore en pleine largeur A4.
        double width = Math.min(m.columnCm() * (m.columns() ? 0.42 : wide ? 0.48 : 0.36), wide ? 7.0 : 4.8);
        double figH = height(img, width, notBlank(caption));
        // Caracteres a ecrire a cote de l'image pour en couvrir la hauteur.
        int needed = (int) (Math.ceil(figH / m.lineCm()) * m.charsPerLine(m.columnCm() - width - 0.3));
        int written = 0;
        for (String t : texts) {
            if (!notBlank(t) || written >= needed) continue;
            written += t.length();
        }
        if (written < needed * 0.9) return Lead.NONE;
        // Hauteur du bloc : l'image, puis le texte qui deborde dessous, puis titre et marges.
        double below = Math.max(0, written - needed) / m.charsPerLine(m.columnCm()) * m.lineCm();
        if (figH + below + 1.5 > m.textHeightCm() * PdfExportService.UNBREAKABLE_MAX_HEIGHT_RATIO) return Lead.NONE;
        return new Lead(body, figure(img, width, caption, "wrap"), needed);
    }
}
