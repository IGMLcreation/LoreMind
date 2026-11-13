package com.loremind.infrastructure.transfer.pdf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.loremind.infrastructure.transfer.pdf.PdfHtml.esc;
import static com.loremind.infrastructure.transfer.pdf.PdfHtml.pageRef;

/**
 * Renvois automatiques vers les fiches (PNJ, adversaires) CITEES dans le texte libre du
 * livret : la premiere mention d'une fiche dans une scene, une fiche ou un texte d'ouverture
 * devient un lien interne suivi de sa page — « Bertoul le colporteur (p. 9) ».
 * <p>
 * Le modele ne lie pas les PNJ aux scenes : la mention dans le texte est la seule reference
 * dont on dispose. Le reperage privilegie donc la PRECISION — un renvoi faux est pire qu'un
 * renvoi absent :
 * <ul>
 *   <li>nom de la fiche, mot entier (jamais dans un autre mot ni un mot compose), sans sa
 *   precision entre parentheses ni son epithete apres une virgule (« Imril (Capitaine de la
 *   Garde) » est cite « Imril ») et sans article initial (« du Maitre de Jais » cite « Le
 *   Maitre de Jais ») ;</li>
 *   <li>un PNJ et un adversaire de meme nom sont la meme personne : le renvoi va a la fiche du
 *   PNJ ; deux PNJ (ou deux adversaires) de meme nom : aucun n'est repere (homonymes) ;</li>
 *   <li>nom d'un seul mot : repere seulement s'il n'apparait nulle part en minuscules dans le
 *   livret (« Rose » ou « Garde » sont aussi des mots courants) ;</li>
 *   <li>nom d'adversaire en plusieurs mots : majuscule initiale indifferente (« un sbire des
 *   masques de suie ») ; nom de PNJ : casse exacte ;</li>
 *   <li>sauf option contraire ({@code shortNames}) : premier mot du nom d'un PNJ, titre saute (« Maelis »
 *   pour « Maelis la Discrete », « Halvrak » pour « Sergent Halvrak Stonebrow »), s'il est
 *   propre a cette personne et n'est ni un mot courant du livret, ni le titre d'une page de
 *   lore.</li>
 * </ul>
 * Jamais dans un titre, un libelle, un lien existant, un tableau d'index ni la fiche de la
 * personne elle-meme. Ne connait que les fiches effectivement presentes dans le livret : une
 * partie non exportee ne produit ni numero de page ni lien.
 */
final class PdfMentions {

    /** Une fiche du livret : ancre de sa carte ({@code npc-12}, {@code enemy-7}) et nom affiche. */
    record Entity(String anchor, String name, boolean npc) {}

    private static final Set<String> ARTICLES = Set.of("le", "la", "les", "un", "une", "the", "a", "an");
    /** Premiers mots qui ne designent personne en particulier : jamais un nom court. */
    private static final Set<String> TITLES = Set.of(
            "maître", "maitre", "maîtresse", "dame", "sire", "seigneur", "messire", "capitaine", "sergent",
            "lieutenant", "commandant", "général", "colonel", "père", "mère", "frère", "sœur", "soeur", "oncle",
            "tante", "roi", "reine", "prince", "princesse", "comte", "comtesse", "baron", "baronne", "duc",
            "duchesse", "docteur", "professeur", "saint", "sainte", "grand", "grande", "vieux", "vieille",
            "petit", "petite", "jeune", "maire", "garde", "chef", "monsieur", "madame", "mademoiselle",
            "lord", "lady", "king", "queen", "master", "mistress", "captain", "brother", "sister", "father",
            "mother", "doctor", "young", "mister", "miss", "elder", "sergeant", "general", "count", "countess",
            "duke", "duchess", "mama", "papa", "little", "great");
    /** Elements dont le texte n'est jamais annote (titres, libelles, liens, index, legendes). */
    private static final Set<String> SKIP_TAGS = Set.of("a", "h1", "h2", "h3", "thead", "th");
    private static final Set<String> SKIP_CLASSES = Set.of("persona-name", "arc-head", "chapter-head", "scene-head",
            "room-head", "field-label", "box-label", "eyebrow", "scene-meta", "caption", "map-page", "annex-table",
            "stat-array", "level", "dropcap", "tech-table");
    /** Une nouvelle unite de lecture : la premiere mention y est de nouveau annotee. */
    private static final Set<String> UNIT_CLASSES = Set.of("scene", "card", "chapter", "arc");
    /** Ancres de la narration : une fiche citee ensuite « apparait » dans cette scene, ce chapitre... */
    private static final List<String> CONTEXT_PREFIXES = List.of("scene-", "ch-", "quest-", "arc-");
    private static final Pattern CLASS_ATTR = Pattern.compile(" class=\"([^\"]*)\"");
    private static final Pattern ID_ATTR = Pattern.compile(" id=\"([^\"]*)\"");
    private static final Pattern HREF_ATTR = Pattern.compile(" href=\"#([^\"]*)\"");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final String NOT_AFTER_WORD = "(?<![\\p{L}\\p{N}])(?<![\\p{L}\\p{N}]-)";
    private static final String NOT_BEFORE_WORD = "(?![\\p{L}\\p{N}])(?!-[\\p{L}\\p{N}])";

    private final Pattern pattern;
    /** Entite de chaque groupe capturant du motif (meme ordre). */
    private final List<Entity> byGroup;

    private PdfMentions(Pattern pattern, List<Entity> byGroup) {
        this.pattern = pattern;
        this.byGroup = byGroup;
    }

    /**
     * @param entities       fiches presentes dans le livret
     * @param reservedTitles titres qui ne peuvent pas servir de nom court (pages de lore)
     * @param shortNames     reperer aussi le premier mot du nom des PNJ
     * @param body           corps du livret (XHTML) : sert a ecarter les mots courants
     */
    static PdfMentions of(List<Entity> entities, Collection<String> reservedTitles, boolean shortNames,
                          CharSequence body) {
        Set<String> words = shortNames || hasSingleWordName(entities) ? wordsOf(body) : Set.of();
        Map<String, Entity> owners = nameOwners(entities);
        // Formes a reperer -> fiche.
        Map<String, Entity> forms = new LinkedHashMap<>();
        for (Entity e : entities) {
            String core = core(e.name());
            if (core == null || owners.get(key(core)) != e) continue;
            boolean single = !core.contains(" ");
            if (single && isCommonWord(core, words)) continue;
            forms.put(core, e);
        }
        if (shortNames) addShortNames(forms, entities, owners, reservedTitles, words);

        List<String> ordered = new ArrayList<>(forms.keySet());
        ordered.sort((a, b) -> b.length() - a.length()); // le nom le plus long d'abord
        StringBuilder regex = new StringBuilder(NOT_AFTER_WORD).append("(?:");
        List<Entity> byGroup = new ArrayList<>();
        for (String form : ordered) {
            Entity e = forms.get(form);
            if (!byGroup.isEmpty()) regex.append('|');
            // Adversaire en plusieurs mots : nom commun, majuscule initiale indifferente.
            regex.append('(').append(formRegex(form, !e.npc() && form.contains(" "))).append(')');
            byGroup.add(e);
        }
        regex.append(')').append(NOT_BEFORE_WORD);
        return new PdfMentions(byGroup.isEmpty() ? null : Pattern.compile(regex.toString()), byGroup);
    }

    /** Aucune fiche reperable : le corps est laisse tel quel. */
    boolean isEmpty() {
        return pattern == null;
    }

    private static boolean hasSingleWordName(List<Entity> entities) {
        for (Entity e : entities) {
            String core = core(e.name());
            if (core != null && !core.contains(" ")) return true;
        }
        return false;
    }

    /**
     * Nom (en minuscules) -&gt; la fiche qu'il designe, ou null s'il est ambigu. Un PNJ et un
     * adversaire de meme nom sont la meme personne (sa fiche et son bloc de stats) : le nom
     * designe le PNJ. Deux PNJ, ou deux adversaires sans PNJ, de meme nom : ambigu.
     */
    private static Map<String, Entity> nameOwners(List<Entity> entities) {
        Map<String, List<Entity>> byName = new LinkedHashMap<>();
        for (Entity e : entities) {
            String core = core(e.name());
            if (core != null) byName.computeIfAbsent(key(core), k -> new ArrayList<>()).add(e);
        }
        Map<String, Entity> owners = new HashMap<>();
        byName.forEach((name, sheets) -> {
            List<Entity> npcs = sheets.stream().filter(Entity::npc).toList();
            owners.put(name, npcs.size() == 1 ? npcs.get(0) : sheets.size() == 1 ? sheets.get(0) : null);
        });
        return owners;
    }

    /** Premier mot (hors titre) du nom d'un PNJ, s'il ne peut designer que lui. */
    private static void addShortNames(Map<String, Entity> forms, List<Entity> entities, Map<String, Entity> owners,
                                      Collection<String> reservedTitles, Set<String> words) {
        // Chaque mot de chaque nom -> personne qui le porte (null si plusieurs personnes).
        Map<String, Entity> tokenOwners = new HashMap<>();
        for (Entity e : entities) {
            String core = core(e.name());
            if (core == null) continue;
            Entity owner = owners.get(key(core));
            Entity person = owner != null ? owner : e; // meme personne en PNJ et en adversaire
            for (String token : new LinkedHashSet<>(List.of(core.split(" ")))) {
                String k = key(token);
                if (!tokenOwners.containsKey(k)) tokenOwners.put(k, person);
                else if (tokenOwners.get(k) != person) tokenOwners.put(k, null);
            }
        }
        Set<String> reserved = new HashSet<>();
        for (String title : reservedTitles) {
            String core = core(title);
            if (core != null) reserved.add(key(core));
        }
        for (Entity e : entities) {
            String core = core(e.name());
            if (!e.npc() || core == null || !core.contains(" ") || owners.get(key(core)) != e) continue;
            String first = firstNameToken(core);
            if (first == null) continue;
            String k = key(first);
            boolean proper = first.length() >= 4 && Character.isUpperCase(first.charAt(0))
                    && first.chars().allMatch(Character::isLetter);
            if (!proper || tokenOwners.get(k) != e || owners.containsKey(k)
                    || reserved.contains(k) || isCommonWord(first, words)) {
                continue;
            }
            forms.putIfAbsent(first, e);
        }
    }

    /** Premier mot du nom qui n'est pas un titre (« Halvrak » pour « Sergent Halvrak Stonebrow »). */
    private static String firstNameToken(String core) {
        for (String token : core.split(" ")) {
            if (!TITLES.contains(key(token))) return token;
        }
        return null;
    }

    private static int firstOf(String s, char a, char b) {
        int ia = s.indexOf(a), ib = s.indexOf(b);
        return ia < 0 ? ib : ib < 0 ? ia : Math.min(ia, ib);
    }

    /**
     * Nom sous lequel le texte cite la fiche : sans la precision entre parentheses ni l'epithete
     * apres une virgule (« Imril (Capitaine de la Garde) », « Krogg, Goblin King »), sans article
     * initial ni espaces superflus ; null s'il est trop court pour etre repere.
     */
    static String core(String name) {
        if (name == null) return null;
        int cut = firstOf(name, '(', ',');
        if (cut > 0) name = name.substring(0, cut);
        String n = name.replace(' ', ' ').replace('’', '\'').strip().replaceAll("\\s+", " ");
        String lower = n.toLowerCase(Locale.ROOT);
        if (lower.startsWith("l'") && n.length() > 2) {
            n = n.substring(2).strip();
        } else {
            int space = n.indexOf(' ');
            if (space > 0 && ARTICLES.contains(lower.substring(0, space))) n = n.substring(space + 1);
        }
        boolean letters = n.chars().filter(Character::isLetter).count() >= 3;
        return letters ? n : null;
    }

    private static String key(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    /** Le mot existe aussi sans majuscule dans le livret : c'est un mot courant, pas un nom. */
    private static boolean isCommonWord(String word, Set<String> words) {
        String lower = word.toLowerCase(Locale.ROOT);
        return !lower.equals(word) && words.contains(lower);
    }

    /** Tous les mots du texte du livret (hors balises), casse conservee. */
    private static Set<String> wordsOf(CharSequence body) {
        Set<String> words = new HashSet<>();
        String html = body.toString();
        int i = 0;
        while (i < html.length()) {
            int lt = html.indexOf('<', i);
            int end = lt < 0 ? html.length() : lt;
            if (end > i) {
                Matcher m = WORD.matcher(html).region(i, end);
                while (m.find()) words.add(m.group());
            }
            if (lt < 0) break;
            int gt = html.indexOf('>', lt);
            if (gt < 0) break;
            i = gt + 1;
        }
        return words;
    }

    /** Motif d'une forme, telle qu'elle apparait dans le XHTML (echappee, espaces et apostrophes varies). */
    private static String formRegex(String form, boolean anyInitialCase) {
        StringBuilder r = new StringBuilder();
        for (int i = 0; i < form.length(); i++) {
            char c = form.charAt(i);
            if (c == ' ') {
                r.append("[ \\u00A0]+");
            } else if (c == '\'') {
                r.append("['’]");
            } else if (i == 0 && anyInitialCase && Character.isLetter(c)) {
                r.append('[').append(Pattern.quote(String.valueOf(Character.toUpperCase(c))))
                        .append(Pattern.quote(String.valueOf(Character.toLowerCase(c)))).append(']');
            } else {
                r.append(Pattern.quote(esc(String.valueOf(c))));
            }
        }
        return r.toString();
    }

    // ====================================================================== Annotation

    /** Element ouvert, avec ce qu'il impose au texte qu'il contient. */
    private record Frame(boolean skip, boolean quiet, String card, boolean dropCap) {}

    /** Etat d'un passage sur le corps du livret. */
    private static final class Pass {
        final Deque<Frame> stack = new ArrayDeque<>();
        /** Fiches deja renvoyees dans l'unite de lecture courante. */
        final Set<String> seen = new HashSet<>();
        final Map<String, Set<String>> appearances = new LinkedHashMap<>();
        /** Ancre de la scene, du chapitre, de la quete ou de l'arc en cours ; null hors narration. */
        String context;
        /** Le texte qui vient continue le mot commence par une lettrine. */
        boolean glued;

        void appears(String sheetAnchor) {
            if (context != null) appearances.computeIfAbsent(sheetAnchor, k -> new LinkedHashSet<>()).add(context);
        }
    }

    /**
     * Annote le corps du livret (remplace son contenu) et rend, pour chaque fiche citee, les
     * ancres des scenes, chapitres, quetes ou arcs ou elle apparait, dans l'ordre du livret.
     */
    Map<String, Set<String>> linkInto(StringBuilder body) {
        Pass pass = new Pass();
        if (isEmpty()) return pass.appearances;
        String html = body.toString();
        StringBuilder out = new StringBuilder(html.length() + 4096);
        int i = 0;
        while (i < html.length()) {
            int lt = html.indexOf('<', i);
            int end = lt < 0 ? html.length() : lt;
            if (end > i) {
                String text = html.substring(i, end);
                Frame top = pass.stack.peek();
                if (top != null && top.skip()) out.append(text);
                else annotate(text, top, pass, out);
            }
            pass.glued = false;
            if (lt < 0) break;
            int gt = html.indexOf('>', lt);
            if (gt < 0) {
                out.append(html, lt, html.length());
                break;
            }
            String tag = html.substring(lt, gt + 1);
            out.append(tag);
            i = gt + 1;
            if (tag.startsWith("</")) {
                if (!pass.stack.isEmpty()) pass.glued = pass.stack.pop().dropCap();
            } else if (!tag.endsWith("/>")) {
                pass.stack.push(open(tag, tagName(tag), pass));
            }
        }
        body.setLength(0);
        body.append(out);
        return pass.appearances;
    }

    private static Frame open(String tag, String name, Pass pass) {
        Frame parent = pass.stack.peek();
        Set<String> classes = Set.of();
        Matcher c = CLASS_ATTR.matcher(tag);
        if (c.find()) classes = Set.of(c.group(1).trim().split("\\s+"));
        Matcher idm = ID_ATTR.matcher(tag);
        String id = idm.find() ? idm.group(1) : "";

        boolean skip = (parent != null && parent.skip()) || SKIP_TAGS.contains(name);
        for (String cls : classes) skip |= SKIP_CLASSES.contains(cls);
        // Texte a lire aux joueurs : la fiche y « apparait », mais on n'y glisse pas de renvoi.
        boolean quiet = (parent != null && parent.quiet()) || classes.contains("readaloud");
        String card = parent != null ? parent.card() : null;
        if (isSheet(id)) card = id;
        if ("h1".equals(name)) pass.context = null; // nouvelle partie : fiches, tables, lore...
        if (CONTEXT_PREFIXES.stream().anyMatch(id::startsWith)) pass.context = id;
        if ("h1".equals(name) || "h2".equals(name) || classes.stream().anyMatch(UNIT_CLASSES::contains)) {
            pass.seen.clear();
        }
        // Un renvoi deja pose par le rendu (adversaires d'un combat) vaut premiere mention.
        if ("a".equals(name) && classes.contains("xref")) {
            Matcher h = HREF_ATTR.matcher(tag);
            if (h.find() && isSheet(h.group(1))) {
                pass.seen.add(h.group(1));
                pass.appears(h.group(1));
            }
        }
        return new Frame(skip, quiet, card, classes.contains("dropcap"));
    }

    private static boolean isSheet(String anchor) {
        return anchor.startsWith("npc-") || anchor.startsWith("enemy-");
    }

    private void annotate(String text, Frame top, Pass pass, StringBuilder out) {
        Matcher m = pattern.matcher(text);
        int last = 0;
        while (m.find()) {
            if (m.start() == 0 && pass.glued) continue; // suite d'un mot coupe par une balise (lettrine)
            Entity e = entityOf(m);
            if (top != null && e.anchor().equals(top.card())) continue; // la fiche ne se cite pas elle-meme
            pass.appears(e.anchor());
            if ((top != null && top.quiet()) || !pass.seen.add(e.anchor())) continue;
            out.append(text, last, m.start())
                    .append("<a class=\"xref\" href=\"#").append(e.anchor()).append("\">").append(m.group())
                    .append("</a> ").append(pageRef(e.anchor()));
            last = m.end();
        }
        out.append(text, last, text.length());
    }

    private Entity entityOf(Matcher m) {
        for (int g = 1; g <= byGroup.size(); g++) {
            if (m.group(g) != null) return byGroup.get(g - 1);
        }
        throw new IllegalStateException("Mention sans fiche : " + m.group());
    }

    private static String tagName(String tag) {
        int start = tag.startsWith("</") ? 2 : 1;
        int end = start;
        while (end < tag.length() && Character.isLetterOrDigit(tag.charAt(end))) end++;
        return tag.substring(start, end).toLowerCase(Locale.ROOT);
    }
}
