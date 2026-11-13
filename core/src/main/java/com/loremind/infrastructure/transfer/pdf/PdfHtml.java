package com.loremind.infrastructure.transfer.pdf;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Primitives de rendu HTML/XHTML du livret PDF, sans etat : echappement XML sur mesure,
 * fragments repetes, formatage, et le rendu « libelle + texte riche » (paragraphes et
 * listes a puces) partage par toutes les sections. Importe en statique par PdfExportService.
 */
final class PdfHtml {

    private PdfHtml() {}

    // ----- Fragments HTML repetes (S1192) -----
    static final String DIV_CLOSE = "</div>";
    static final String SPAN_CLOSE = "</span>";
    static final String TBODY_TABLE_CLOSE = "</tbody></table>";
    static final String TD_TR_CLOSE = "</td></tr>";
    static final String H3_FOLDER_OPEN = "<h3 class=\"folder\" id=\"";

    static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** Balise d'ouverture de ligne avec alternance de fond (zebra striping) : appeler en {@code trTag(row++)}. */
    static String trTag(int row) {
        return row % 2 == 1 ? "<tr class=\"alt\">" : "<tr>";
    }

    /** Un signet PDF (childrenHtml : signets enfants deja rendus, ou chaine vide). */
    static String bookmark(String name, String anchor, String childrenHtml) {
        return "<bookmark name=\"" + esc(name == null ? "" : name) + "\" href=\"#" + anchor + "\">"
                + childrenHtml + "</bookmark>";
    }

    static String cm(double v) {
        return String.format(Locale.ROOT, "%.1fcm", v);
    }

    /** Un lieu/moment assez court pour la ligne de contexte de scene (sinon champ normal). */
    static boolean isMetaShort(String s) {
        return s == null || (!s.contains("\n") && !s.contains("\r") && s.trim().length() <= 90);
    }

    /**
     * Echappe le texte pour XHTML et retire les caracteres interdits en XML 1.0.
     * Les glyphes exotiques (fleches, ≈, cyrillique...) sont couverts par les polices
     * DejaVu embarquees ; seuls les emojis (hors plan de base, absents de DejaVu)
     * sont retires pour ne pas sortir en "#".
     */
    static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 && c != '\n' && c != '\t') continue; // \r normalise en amont
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\u202F', '\u2007' -> b.append('\u00A0'); // espaces fines (U+202F, U+2007) -> insecable
                default -> {
                    if (!Character.isSurrogate(c)) b.append(c); // emojis : sans glyphe, on retire
                }
            }
        }
        return b.toString();
    }

    /** Comme esc, mais les sauts de ligne deviennent des &lt;br/&gt;. */
    static String multiline(String s) {
        if (s == null) return "";
        return esc(s.replace("\r\n", "\n").replace('\r', '\n')).replace("\n", "<br/>");
    }

    // ----- Bloc "libelle + texte" -----

    /** Un paragraphe (lignes jointes par &lt;br/&gt;) ou une liste a puces. */
    record TextBlock(boolean list, List<String> lines) {}

    /**
     * ENCADRE special (codes visuels des livres de JdR) : "readaloud" = texte a lire aux
     * joueurs (parchemin, filets or), "secret" = reserve au MJ (violet tirete), "combat" =
     * rencontre (accent rouge). Libelle sur sa propre ligne, contenu en blocs.
     */
    static void box(StringBuilder b, String cssClass, String label, String value) {
        if (!notBlank(value)) return;
        boolean longText = isLongBox(value);
        b.append("<div class=\"box ").append(cssClass).append(longText ? " flow" : "").append("\">");
        b.append("<div class=\"box-label\">").append(esc(label)).append(DIV_CLOSE);
        List<TextBlock> blocks = parseBlocks(value);
        for (int i = 0; i < blocks.size(); i++) {
            TextBlock t = blocks.get(i);
            if (t.list()) {
                b.append("<ul>");
                for (String line : t.lines()) b.append("<li>").append(esc(line)).append("</li>");
                b.append("</ul>");
            } else if (i == 0) {
                b.append(paragraphHtml(t));
            } else {
                b.append("<div class=\"para\">").append(paragraphHtml(t)).append(DIV_CLOSE);
            }
        }
        b.append(DIV_CLOSE);
    }

    /** Borne conservative des encadres qui peuvent rester entiers dans une colonne A4. */
    static boolean isLongBox(String text) {
        return text.length() > 900 || text.lines().count() > 12;
    }

    /**
     * Bloc "libelle en tete de ligne + valeur" si la valeur est non vide. Le libelle est
     * rendu EN LIGNE devant le premier paragraphe (style stat-block : compact et balayable),
     * les paragraphes suivants et les listes a puces (lignes "- ...") en dessous.
     */
    static void block(StringBuilder b, String label, String value) {
        block(b, label, value, null);
    }

    /** Variante avec classe CSS additionnelle sur le champ (ex : "ambiance" -> italique). */
    static void block(StringBuilder b, String label, String value, String extraClass) {
        if (!notBlank(value)) return;
        List<TextBlock> blocks = parseBlocks(value);
        b.append("<div class=\"field").append(extraClass != null ? " " + extraClass : "")
                .append("\"><span class=\"field-label\">").append(esc(label)).append(SPAN_CLOSE);
        int i = 0;
        if (!blocks.isEmpty() && !blocks.get(0).list()) {
            b.append(paragraphHtml(blocks.get(0)));
            i = 1;
        }
        for (; i < blocks.size(); i++) {
            TextBlock t = blocks.get(i);
            if (t.list()) {
                b.append("<ul>");
                for (String line : t.lines()) b.append("<li>").append(esc(line)).append("</li>");
                b.append("</ul>");
            } else {
                b.append("<div class=\"para\">").append(paragraphHtml(t)).append(DIV_CLOSE);
            }
        }
        b.append(DIV_CLOSE);
    }

    // ----- Renvois internes (« voir p. 12 ») -----

    private static final java.util.regex.Pattern ID_ATTR = java.util.regex.Pattern.compile(" id=\"([^\"]+)\"");
    private static final java.util.regex.Pattern XREF = java.util.regex.Pattern.compile(
            "<a class=\"xref\" href=\"#([^\"]+)\">(.*?)</a>");
    private static final java.util.regex.Pattern PREF = java.util.regex.Pattern.compile(
            "<a class=\"pref\" href=\"#([^\"]+)\"></a>");

    /** Nom cliquable vers une ancre du livret (retire par {@link #resolveRefs} si l'ancre manque). */
    static String xref(String anchor, String text) {
        return "<a class=\"xref\" href=\"#" + anchor + "\">" + esc(text) + "</a>";
    }

    /** Numero de page de l'ancre, rendu « (p. 12) » par target-counter (cf. export.css). */
    static String pageRef(String anchor) {
        return "<a class=\"pref\" href=\"#" + anchor + "\"></a>";
    }

    /**
     * Neutralise les renvois vers des ancres absentes du document (partie non exportee,
     * scene d'une quete exclue...) : le nom reste en texte simple, le numero de page disparait.
     * openhtmltopdf ne sait pas resoudre target-counter vers une ancre inexistante.
     */
    static String resolveRefs(String html) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        java.util.regex.Matcher m = ID_ATTR.matcher(html);
        while (m.find()) ids.add(m.group(1));
        String out = XREF.matcher(html).replaceAll(r -> ids.contains(r.group(1))
                ? java.util.regex.Matcher.quoteReplacement(r.group())
                : java.util.regex.Matcher.quoteReplacement(r.group(2)));
        return PREF.matcher(out).replaceAll(r -> ids.contains(r.group(1))
                ? java.util.regex.Matcher.quoteReplacement(r.group()) : "");
    }

    /**
     * Champ « libelle + elements » dont les elements sont DEJA du HTML (renvois, liens) :
     * un seul element en ligne apres le libelle, plusieurs en liste a puces.
     */
    static void blockHtml(StringBuilder b, String label, List<String> htmlItems) {
        if (htmlItems == null || htmlItems.isEmpty()) return;
        b.append("<div class=\"field\"><span class=\"field-label\">").append(esc(label)).append(SPAN_CLOSE);
        if (htmlItems.size() == 1) {
            b.append(htmlItems.get(0));
        } else {
            b.append("<ul>");
            for (String item : htmlItems) b.append("<li>").append(item).append("</li>");
            b.append("</ul>");
        }
        b.append(DIV_CLOSE);
    }

    /** Texte courant sans libelle : paragraphes et listes a puces (« - ... »). */
    static void prose(StringBuilder b, String value) {
        if (!notBlank(value)) return;
        for (TextBlock t : parseBlocks(value)) {
            if (t.list()) {
                b.append("<ul class=\"prose-list\">");
                for (String line : t.lines()) b.append("<li>").append(esc(line)).append("</li>");
                b.append("</ul>");
            } else {
                b.append("<p class=\"prose\">").append(paragraphHtml(t)).append("</p>");
            }
        }
    }

    /**
     * Texte d'ouverture (theme Parchemin) : texte courant sans libelle. Le premier paragraphe
     * recoit une lettrine s'il commence par une lettre et compte au moins {@code dropCapMinChars}
     * caracteres — plus court, la lettrine depasserait du paragraphe. La lettrine est un span
     * flottant : openhtmltopdf ignore {@code float} sur le pseudo-element {@code :first-letter}.
     */
    static void lead(StringBuilder b, String value, int dropCapMinChars) {
        if (!notBlank(value)) return;
        StringBuilder text = new StringBuilder();
        prose(text, value);
        String first = value.strip();
        String open = "<p class=\"prose\">";
        boolean dropCap = text.indexOf(open) == 0 && Character.isLetter(first.charAt(0))
                && text.indexOf("</p>") - open.length() >= dropCapMinChars;
        b.append("<div class=\"lead\">");
        if (dropCap) {
            b.append("<p class=\"prose has-dropcap\"><span class=\"dropcap\">")
                    .append(esc(first.substring(0, 1).toUpperCase(Locale.ROOT))).append(SPAN_CLOSE)
                    .append(text, open.length() + 1, text.length());
        } else {
            b.append(text);
        }
        b.append(DIV_CLOSE);
    }

    private static String paragraphHtml(TextBlock t) {
        StringBuilder p = new StringBuilder();
        for (int i = 0; i < t.lines().size(); i++) {
            if (i > 0) p.append("<br/>");
            p.append(esc(t.lines().get(i)));
        }
        return p.toString();
    }

    /**
     * Decoupe un texte brut en blocs : les lignes vides separent les paragraphes, les
     * lignes commencant par "- ", "• " ou "* " deviennent de vraies listes a puces.
     */
    private static List<TextBlock> parseBlocks(String value) {
        String norm = value.replace("\r\n", "\n").replace('\r', '\n');
        List<TextBlock> blocks = new ArrayList<>();
        List<String> cur = new ArrayList<>();
        boolean curList = false;
        for (String line : norm.split("\n", -1)) {
            String t = line.trim();
            if (t.isEmpty()) {
                if (!cur.isEmpty()) blocks.add(new TextBlock(curList, cur));
                cur = new ArrayList<>();
                continue;
            }
            boolean bullet = t.startsWith("- ") || t.startsWith("• ") || t.startsWith("* ");
            if (!cur.isEmpty() && bullet != curList) {
                blocks.add(new TextBlock(curList, cur));
                cur = new ArrayList<>();
            }
            curList = bullet;
            cur.add(bullet ? t.substring(2).trim() : t);
        }
        if (!cur.isEmpty()) blocks.add(new TextBlock(curList, cur));
        return blocks;
    }
}
