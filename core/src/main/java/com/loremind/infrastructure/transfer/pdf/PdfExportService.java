package com.loremind.infrastructure.transfer.pdf;

import com.loremind.domain.campaigncontext.CampaignPublication;
import com.loremind.domain.campaigncontext.bestiary.NpcStory;
import com.loremind.domain.campaigncontext.quest.NodeType;
import com.loremind.domain.campaigncontext.quest.Prerequisite;
import com.loremind.domain.campaigncontext.quest.QuestNodeRef;
import com.loremind.application.campaigncontext.ImplicitArc;
import com.loremind.domain.campaigncontext.structure.ArcType;
import com.loremind.domain.campaigncontext.structure.ImagePlacement;
import com.loremind.domain.campaigncontext.structure.Room;
import com.loremind.domain.campaigncontext.structure.RoomBranch;
import com.loremind.domain.campaigncontext.structure.SceneBranch;
import com.loremind.domain.shared.template.FieldType;
import com.loremind.domain.shared.template.TemplateField;
import com.loremind.infrastructure.persistence.entity.*;
import com.loremind.infrastructure.persistence.jpa.*;
import com.loremind.infrastructure.transfer.pdf.PdfExportOptions.LoreScope;
import com.loremind.infrastructure.transfer.pdf.PdfExportOptions.Section;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder;
import com.openhtmltopdf.pdfboxout.PagePosition;
import com.openhtmltopdf.pdfboxout.PdfBoxRenderer;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.openhtmltopdf.render.Box;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static com.loremind.infrastructure.transfer.pdf.PdfHtml.*;

/**
 * Export d'UNE campagne en livret PDF (joli document imprimable) : structure narrative
 * (arcs/chapitres/scenes), quetes, PNJ &amp; ennemis (bestiaire), lore, et battlemaps en
 * illustration.
 * <p>
 * Mise en page "livre de jeu de role" : couverture, sommaire imprime avec numeros de
 * page (target-counter), en-tete courant, corps en serif avec libelles de champs en
 * tete de ligne (style stat-block), caracteristiques en tableau horizontal compact.
 * <p>
 * Le livret reflete la FUSION quete/conteneur de l'arbre (cf. QuestService) : l'arc
 * technique SYSTEM (« Quetes libres ») est masque, un chapitre-conteneur est rendu
 * comme « Quete » avec les champs de sa quete fusionnes, et la partie « Quetes » ne
 * liste que les quetes SANS conteneur dans la narration (libres ou transversales) —
 * pas de doublon avec les arcs/chapitres.
 * <p>
 * Rendu XHTML+CSS -&gt; PDF via openhtmltopdf (100 % JVM). Les images sont rincees,
 * redimensionnees et re-encodees en JPEG (ImageIO + decodeur WebP TwelveMonkeys) puis
 * embarquees en data-URI : garantit le rendu (WebP compris) et borne la taille du PDF.
 */
@Service
public class PdfExportService {

    private static final Logger log = LoggerFactory.getLogger(PdfExportService.class);

    /** Hauteur max affichee d'une illustration : evite qu'une image portrait mange la page. */
    private static final double ILLUSTRATION_MAX_HEIGHT_CM = 11.0;
    /** Hauteur max affichee d'un portrait de fiche (colonne de 3cm de large). */
    private static final double PORTRAIT_MAX_HEIGHT_CM = 4.5;
    /** Largeur d'un portrait encadre (theme Parchemin), cadre compris. */
    private static final double PORTRAIT_FRAMED_WIDTH_CM = 3.3;

    // ----- Libelles/police repetes (S1192 ; fragments HTML generiques dans PdfHtml) -----
    private static final String FONT_SERIF = "DejaVu Serif";
    private static final String FONT_SANS = "DejaVu Sans";
    /** Theme Parchemin : serif de lecture et capitales de titrage (toutes deux sous licence OFL). */
    private static final String FONT_PARCHMENT_TEXT = "Crimson Text";
    private static final String FONT_PARCHMENT_TITLE = "Cinzel";
    /** Crimson Text a un oeil plus petit que DejaVu : corps agrandi pour une lecture equivalente. */
    private static final double PARCHMENT_BODY_SCALE = 1.1;
    /** Teinte claire du theme Parchemin : fond des fiches, et sous les images a zones transparentes. */
    private static final Color PARCHMENT_MATTE = new Color(0xf8f2de);
    /**
     * Part de la hauteur utile d'une page qu'un bandeau d'ouverture peut occuper, et part qu'un
     * bloc insecable (image, image habillee) peut occuper dans une colonne. Les deux se tiennent :
     * sous un bandeau et ses titres, il doit rester de quoi loger le plus haut bloc insecable — le
     * moteur ne sait le repousser qu'une fois, dans la colonne voisine de la MEME page ; s'il n'y
     * tient pas non plus, il est coupe au bas de la page.
     */
    private static final double BANNER_MAX_HEIGHT_RATIO = 0.40;
    static final double UNBREAKABLE_MAX_HEIGHT_RATIO = 0.44;
    /** Ouverture de la couverture illustree a fond perdu (reperee pour ne pas la recouvrir). */
    private static final String ILLUSTRATED_COVER_OPEN = "<div class=\"cover cover-illustrated\">";
    private static final String ANCHOR_PART_NARRATIVE = "part-narrative";
    private static final String LABEL_DESCRIPTION = "Description";
    private static final String LABEL_OBJECTIFS_JOUEURS = "Objectifs joueurs";
    private static final String LABEL_ENJEUX_NARRATIFS = "Enjeux narratifs";
    private static final String CSS_SECRET = "secret";
    private static final String LABEL_NOTES_MJ = "Notes MJ";
    private static final String LABEL_SANS_DOSSIER = "Sans dossier";
    private static final String LABEL_THEMES = "Thèmes";
    private static final String LABEL_ENJEUX = "Enjeux";
    private static final String LABEL_RECOMPENSES = "Récompenses";
    private static final String LABEL_RESOLUTION = "Résolution";
    private static final String LABEL_CONDITIONS = "Conditions de déblocage";
    private static final String LABEL_NOEUDS = "Nœuds liés";

    private final CampaignJpaRepository campaignRepo;
    private final NpcJpaRepository npcRepo;
    private final EnemyJpaRepository enemyRepo;
    private final RandomTableJpaRepository randomTableRepo;
    private final GameSystemJpaRepository gameSystemRepo;
    private final LoreNodeJpaRepository loreNodeRepo;
    private final PageJpaRepository pageRepo;
    private final TemplateJpaRepository templateRepo;
    private final PdfStructureLoader structureLoader;
    private final PdfImageEncoder imageEncoder;

    public PdfExportService(CampaignJpaRepository campaignRepo,
                            NpcJpaRepository npcRepo, EnemyJpaRepository enemyRepo,
                            RandomTableJpaRepository randomTableRepo,
                            GameSystemJpaRepository gameSystemRepo,
                            LoreNodeJpaRepository loreNodeRepo, PageJpaRepository pageRepo,
                            TemplateJpaRepository templateRepo,
                            PdfStructureLoader structureLoader, PdfImageEncoder imageEncoder) {
        this.campaignRepo = campaignRepo;
        this.npcRepo = npcRepo;
        this.enemyRepo = enemyRepo;
        this.randomTableRepo = randomTableRepo;
        this.gameSystemRepo = gameSystemRepo;
        this.loreNodeRepo = loreNodeRepo;
        this.pageRepo = pageRepo;
        this.templateRepo = templateRepo;
        this.structureLoader = structureLoader;
        this.imageEncoder = imageEncoder;
    }

    /** Nom de la campagne (pour le nom de fichier). @throws NoSuchElementException si absente. */
    public String campaignName(String campaignId) {
        return campaign(campaignId).getName();
    }

    /** Livret MJ complet en A4 (options par défaut). @throws NoSuchElementException si absente. */
    public byte[] export(String campaignId) {
        return export(campaignId, PdfExportOptions.defaults());
    }

    /** Construit le PDF de la campagne selon les options. @throws NoSuchElementException si absente. */
    public byte[] export(String campaignId, PdfExportOptions options) {
        options = options != null ? options : PdfExportOptions.defaults();
        CampaignJpaEntity campaign = campaign(campaignId);
        // Une image « fondue en bas de page » n'a sa place qu'une fois la mise en page faite. Si
        // le blanc ne suffit pas, le livret est recompose sans elle (elle reprend sa place
        // ordinaire) : deux passes au plus, et une seule quand rien n'est a fondre.
        Set<String> unfaded = new HashSet<>();
        List<FadeSlot> slots = new ArrayList<>();
        byte[] pdf = render(buildXhtml(campaign, options, unfaded, slots), options, slots, unfaded);
        if (pdf != null) return pdf;
        slots = new ArrayList<>();
        return render(buildXhtml(campaign, options, unfaded, slots), options, slots, null);
    }

    /**
     * Rend le document. Null si une image a fondre n'a pas la place qu'il lui faut : son
     * identifiant est alors ajoute a {@code rejected} (non nul a la premiere passe seulement).
     */
    private byte[] render(String xhtml, PdfExportOptions options, List<FadeSlot> slots, Set<String> rejected) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            registerFonts(builder, options);
            builder.withHtmlContent(xhtml, null);
            builder.toStream(out);
            try (var renderer = builder.buildPdfRenderer(); var document = renderer.getPdfDocument()) {
                renderer.layout();
                renderer.createPDFWithoutClosing();
                // Le moteur ne sait situer un element sur sa page qu'une fois les pages ecrites.
                List<PdfParchmentDecor.Fade> fades = placeFades(renderer, options, slots, rejected);
                if (fades == null) return null;
                if (options.parchment()) {
                    PdfParchmentDecor.draw(document, options, xhtml.contains(ILLUSTRATED_COVER_OPEN), fades);
                } else {
                    PdfPageOrnaments.draw(document, options);
                }
                document.save(out);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Echec de la generation du PDF", e);
        }
    }

    /** Document XHTML intermédiaire (exposé au paquet pour les tests de contenu). */
    String xhtml(String campaignId, PdfExportOptions options) {
        return buildXhtml(campaign(campaignId), options != null ? options : PdfExportOptions.defaults(),
                Set.of(), new ArrayList<>());
    }

    // ====================================================================== Images fondues

    /** Emplacement reserve dans la page pour une image fondue, dessinee apres la pagination. */
    record FadeSlot(String anchor, String mark, String imageId, PdfBrushFade.Edge edge, double aspect) {}

    private static final java.util.regex.Pattern FADE_ANCHOR = java.util.regex.Pattern.compile("^fade-(top|bottom|mark)-\\d+$");

    /**
     * Situe chaque image fondue d'apres la position, apres mise en page, de son emplacement
     * reserve. Null si l'une d'elles n'a pas la place voulue et qu'une seconde passe est
     * possible ({@code rejected} non nul) ; a la seconde passe, une image sans place n'est
     * simplement pas dessinee.
     */
    private List<PdfParchmentDecor.Fade> placeFades(PdfBoxRenderer renderer, PdfExportOptions options,
                                                    List<FadeSlot> slots, Set<String> rejected) {
        List<PdfParchmentDecor.Fade> fades = new ArrayList<>();
        if (slots.isEmpty()) return fades;
        Map<String, PagePosition<Box>> positions = new HashMap<>();
        for (PagePosition<Box> p : renderer.findPagePositionsByID(FADE_ANCHOR)) positions.put(p.getId(), p);
        boolean retry = false;
        for (FadeSlot slot : slots) {
            PagePosition<Box> p = positions.get(slot.anchor());
            PdfParchmentDecor.Area area = p == null ? null : PdfParchmentDecor.fadeArea(options.format(), slot.edge(),
                    p.getY(), p.getHeight(), slot.aspect());
            PdfBrushFade.Edge edge = slot.edge();
            // Pas de blanc sur toute la largeur : en deux colonnes, il en reste peut-etre sous la
            // fin du texte, dans la colonne de droite (repere pose en fin de chapitre ou d'arc).
            PagePosition<Box> mark = slot.mark() == null ? null : positions.get(slot.mark());
            if (area == null && p != null && mark != null && mark.getPageNo() == p.getPageNo()) {
                area = PdfParchmentDecor.cornerArea(options.format(), mark.getX(), mark.getY(), mark.getHeight());
                edge = PdfBrushFade.Edge.TOP_LEFT;
            }
            if (area == null) {
                if (rejected != null) {
                    rejected.add(slot.imageId());
                    retry = true;
                }
                continue;
            }
            BufferedImage image = imageEncoder.raster(slot.imageId(),
                    PdfImageEncoder.Spec.of(PdfImageEncoder.ILLUSTRATION_MAX).cropped(area.width() / area.height()));
            if (image != null) {
                fades.add(new PdfParchmentDecor.Fade(p.getPageNo(), area, image, edge, slot.imageId().hashCode()));
            }
        }
        return retry ? null : fades;
    }

    private CampaignJpaEntity campaign(String campaignId) {
        return campaignRepo.findById(Long.parseLong(campaignId))
                .orElseThrow(() -> new NoSuchElementException("Campagne introuvable : " + campaignId));
    }

    // ====================================================================== Polices

    /**
     * Enregistre les polices DejaVu embarquées (resources/fonts, licence libre incluse) :
     * couverture Unicode tres large (fleches, ≈, cyrillique...) et vrais gras/italiques,
     * la ou les polices de base PDF ne couvrent que WinAnsi. Sous-ensemble embarque
     * (subset=true) : seuls les glyphes utilises entrent dans le PDF.
     * Si une ressource manque, le CSS retombe sur serif/sans-serif de base.
     */
    private void registerFonts(PdfRendererBuilder builder, PdfExportOptions options) {
        if (options.parchment()) {
            // DejaVu reste enregistree a la suite : repli glyphe par glyphe (fleches, ≈, cyrillique...).
            font(builder, "/fonts/CrimsonText-Regular.ttf", FONT_PARCHMENT_TEXT, 400, BaseRendererBuilder.FontStyle.NORMAL);
            font(builder, "/fonts/CrimsonText-Bold.ttf", FONT_PARCHMENT_TEXT, 700, BaseRendererBuilder.FontStyle.NORMAL);
            font(builder, "/fonts/CrimsonText-Italic.ttf", FONT_PARCHMENT_TEXT, 400, BaseRendererBuilder.FontStyle.ITALIC);
            font(builder, "/fonts/CrimsonText-BoldItalic.ttf", FONT_PARCHMENT_TEXT, 700, BaseRendererBuilder.FontStyle.ITALIC);
            font(builder, "/fonts/Cinzel-Regular.ttf", FONT_PARCHMENT_TITLE, 400, BaseRendererBuilder.FontStyle.NORMAL);
            font(builder, "/fonts/Cinzel-Bold.ttf", FONT_PARCHMENT_TITLE, 700, BaseRendererBuilder.FontStyle.NORMAL);
        }
        font(builder, "/fonts/DejaVuSerif.ttf", FONT_SERIF, 400, BaseRendererBuilder.FontStyle.NORMAL);
        font(builder, "/fonts/DejaVuSerif-Bold.ttf", FONT_SERIF, 700, BaseRendererBuilder.FontStyle.NORMAL);
        font(builder, "/fonts/DejaVuSerif-Italic.ttf", FONT_SERIF, 400, BaseRendererBuilder.FontStyle.ITALIC);
        font(builder, "/fonts/DejaVuSerif-BoldItalic.ttf", FONT_SERIF, 700, BaseRendererBuilder.FontStyle.ITALIC);
        font(builder, "/fonts/DejaVuSans.ttf", FONT_SANS, 400, BaseRendererBuilder.FontStyle.NORMAL);
        font(builder, "/fonts/DejaVuSans-Bold.ttf", FONT_SANS, 700, BaseRendererBuilder.FontStyle.NORMAL);
        font(builder, "/fonts/DejaVuSans-Oblique.ttf", FONT_SANS, 400, BaseRendererBuilder.FontStyle.ITALIC);
        font(builder, "/fonts/DejaVuSans-BoldOblique.ttf", FONT_SANS, 700, BaseRendererBuilder.FontStyle.ITALIC);
    }

    private void font(PdfRendererBuilder builder, String resource, String family,
                      int weight, BaseRendererBuilder.FontStyle style) {
        if (PdfExportService.class.getResource(resource) == null) {
            log.warn("Police absente du classpath, repli polices de base : {}", resource);
            return;
        }
        builder.useFont(() -> PdfExportService.class.getResourceAsStream(resource), family, weight, style, true);
    }

    // ====================================================================== XHTML

    /** Entree du sommaire imprime (niveau 0 = partie, 1 = arc/dossier/quete, 2 = chapitre). */
    private record TocEntry(int level, String title, String anchor) {}

    /**
     * Contexte de rendu : les sections ecrivent leur corps et alimentent les signets,
     * le sommaire et les compteurs (repris ensuite sur la couverture).
     */
    static final class Ctx {
        final PdfExportOptions opt;
        /** Version MJ : les contenus reserves au MJ (secrets, consequences, combats...) sont rendus. */
        final boolean gm;
        /** Theme Parchemin : textes d'ouverture sans libelle (lettrine), fiches d'adversaires en bloc de stats. */
        final boolean parchment;
        final StringBuilder body = new StringBuilder();
        /** Cartes rendues en annexe (par scene), ou null si l'annexe Cartes n'est pas demandee. */
        Map<Long, List<PdfAppendices.MapPage>> maps;
        final StringBuilder bookmarks = new StringBuilder();
        final List<TocEntry> toc = new ArrayList<>();
        int scenes;
        int quests;
        int npcs;
        int enemies;
        int randomTables;
        int lorePages;
        private boolean columns;
        /** Images deja preparees pendant cet export (une ouverture ou une image habillee est d'abord mesuree). */
        private final Map<String, PdfImage> images = new HashMap<>();
        /** Longueur du corps juste apres le dernier element qui laisse le texte en haut d'une page. */
        private int pageTopMark = -1;
        /** Largeur utile dans la fiche en cours (champs IMAGE d'une fiche ou d'une page de lore) ; 0 hors fiche. */
        double cardWidthCm;
        /** Images qui ne peuvent pas etre fondues dans la page (pas la place) : elles reprennent leur place ordinaire. */
        Set<String> unfaded = Set.of();
        /** Emplacements reserves aux images fondues, dans l'ordre du livret. */
        List<FadeSlot> fades = new ArrayList<>();
        /** Repere pose a la fin du texte courant, en attente de l'emplacement d'image fondue qui le suit. */
        String fadeMark;
        /** L'unique arc est l'arc cree d'office : ni titre, ni entree de sommaire, ni signet a son nom. */
        boolean implicitArc;

        Ctx(PdfExportOptions opt) {
            this.opt = opt;
            this.gm = opt.gmContent();
            this.parchment = opt.parchment();
        }

        void addToc(int level, String title, String anchor) {
            toc.add(new TocEntry(level, title, anchor));
        }

        double contentWidthCm() {
            double width = opt.format().contentWidthCm();
            return columns ? (width - 0.8) / 2 : width;
        }

        /** Le petit format garde une colonne ; les tables et cartes restent hors du flux. */
        void beginColumns() {
            columns = opt.format() == PdfExportOptions.PageFormat.A4
                    || (parchment && opt.format() == PdfExportOptions.PageFormat.LETTER);
            if (columns) body.append("<div class=\"editorial-flow\">");
        }

        void endColumns() {
            if (columns) body.append(DIV_CLOSE);
            columns = false;
        }

        /** Rien n'a ete ecrit depuis : seul un titre precede, en haut d'une page. */
        void markPageTop() {
            pageTopMark = body.length();
        }

        boolean atPageTop() {
            return pageTopMark == body.length();
        }

        double textHeightCm() {
            PdfExportOptions.PageFormat f = opt.format();
            return f.heightCm - f.marginTopCm - f.marginBottomCm;
        }

        double bodyPt() {
            return opt.format().bodyPt * (parchment ? PARCHMENT_BODY_SCALE : 1);
        }

        /** Geometrie du texte courant, la ou l'on ecrit (colonne ou pleine largeur). */
        PdfFigures.Measure measure() {
            return new PdfFigures.Measure(contentWidthCm(), textHeightCm(), bodyPt(), columns);
        }

        /** Preparation des illustrations : sur parchemin, la transparence s'aplatit sur la teinte claire. */
        PdfImageEncoder.Spec imageSpec(int maxDim) {
            PdfImageEncoder.Spec spec = PdfImageEncoder.Spec.of(maxDim);
            return opt.parchmentBackground() ? spec.matte(PARCHMENT_MATTE) : spec;
        }

        /**
         * Texte d'ouverture d'un arc, d'un chapitre ou d'une quete (reserve au MJ). Classique :
         * champ « Description ». Parchemin : texte courant sans libelle, lettrine si le premier
         * paragraphe couvre au moins trois lignes.
         */
        void opening(String value) {
            if (!gm) return;
            if (parchment) lead(body, value, dropCapMinChars());
            else block(body, LABEL_DESCRIPTION, value);
        }

        /** Longueur a partir de laquelle un paragraphe couvre la hauteur d'une lettrine (trois lignes). */
        int dropCapMinChars() {
            return columns ? 175 : 270;
        }

        /** Champ reserve au MJ : absent de la version joueurs. */
        void gmBlock(String label, String value) {
            if (gm) block(body, label, value);
        }

        /** Encadre reserve au MJ : absent de la version joueurs. */
        void gmBox(String cssClass, String label, String value) {
            if (gm) box(body, cssClass, label, value);
        }
    }

    private String buildXhtml(CampaignJpaEntity campaign, PdfExportOptions opt, Set<String> unfaded,
                              List<FadeSlot> fadeSlots) {
        List<TemplateField> npcTemplate = resolveTemplate(campaign.getGameSystemId(), true);
        List<TemplateField> enemyTemplate = resolveTemplate(campaign.getGameSystemId(), false);
        CampaignPublication pub = campaign.getPublication() != null
                ? campaign.getPublication() : CampaignPublication.empty();

        // Les sections d'abord (elles remplissent sommaire + compteurs), la couverture
        // et le sommaire sont assembles ensuite en tete de document.
        Structure st = structureLoader.load(campaign);
        Ctx ctx = new Ctx(opt);
        ctx.unfaded = unfaded;
        ctx.fades = fadeSlots;
        // Cartes encodees d'abord : les scenes y renvoient au lieu de les afficher en petit.
        if (opt.includes(Section.MAPS)) ctx.maps = PdfAppendices.collectMaps(st, imageEncoder);
        List<PersonaRow> npcRows = opt.includes(Section.NPCS) ? npcEntries(campaign) : List.of();
        List<PersonaRow> enemyRows = opt.includes(Section.ENEMIES) ? enemyEntries(campaign) : List.of();
        introduction(ctx, campaign, pub, st);
        if (opt.includes(Section.NARRATIVE)) narrative(ctx, st);
        if (opt.includes(Section.QUESTS)) {
            ctx.quests = st.quests.size();
            quests(ctx, st);
        }
        personas(ctx, "part-npcs", "Personnages non-joueurs (PNJ)", npcRows, npcTemplate, false);
        personas(ctx, "part-enemies", "Bestiaire", enemyRows, enemyTemplate, true);
        if (opt.includes(Section.TABLES)) randomTables(ctx, campaign);
        if (opt.includes(Section.LORE)) lore(ctx, campaign, st);
        // Fiches citees dans le texte : renvoi « (p. N) » et lien, AVANT les annexes (leurs index
        // listent les scenes ou chaque fiche apparait) et sans toucher aux pages de cartes.
        Map<String, Set<String>> mentions = PdfMentions
                .of(mentionEntities(npcRows, enemyRows), loreTitles(campaign), opt.shortNameRefs(), ctx.body)
                .linkInto(ctx.body);
        if (opt.includes(Section.APPENDIX) && ctx.gm) appendix(ctx, st, npcRows, enemyRows, mentions);
        if (ctx.maps != null) PdfAppendices.mapsPart(ctx, ctx.maps);

        StringBuilder full = new StringBuilder();
        cover(full, ctx, campaign, pub);
        creditsPage(full, campaign, pub);
        full.append(tocHtml(ctx.toc));
        full.append(ctx.body);
        String body = resolveRefs(full.toString());

        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\" lang=\"fr\" xml:lang=\"fr\"><head><meta charset=\"utf-8\"/>\n"
                + documentInfo(campaign, pub)
                + "<style>" + cssFor(campaign.getName(), opt) + "</style>\n"
                + "<bookmarks>" + ctx.bookmarks + "</bookmarks>\n"
                + "</head><body>" + body + "</body></html>";
    }

    /**
     * Annexes MJ : revelations et indices, index des PNJ et des adversaires (avec leurs
     * apparitions). Les index ne listent que les fiches presentes dans le livret.
     */
    private void appendix(Ctx ctx, Structure st, List<PersonaRow> npcRows, List<PersonaRow> enemyRows,
                          Map<String, Set<String>> mentions) {
        StringBuilder annex = new StringBuilder();
        PdfAppendices.revelations(annex, st);
        // Apparitions : adversaires lies aux scenes (structure) et fiches citees dans leur texte.
        Map<String, List<String>> appearances = PdfAppendices.appearances(st, mentions);
        PdfAppendices.index(annex, "annex-npcs", "Index des PNJ", indexRows(npcRows, "npc-"), appearances);
        PdfAppendices.index(annex, "annex-enemies", "Index des adversaires", indexRows(enemyRows, "enemy-"),
                appearances);
        if (annex.isEmpty()) return;
        ctx.body.append("<h1 class=\"part\" id=\"part-annex\">Annexes</h1>").append(annex);
        ctx.addToc(0, "Annexes", "part-annex");
        ctx.bookmarks.append(bookmark("Annexes", "part-annex", ""));
    }

    /** Fiches presentes dans le livret : les seules que le texte peut citer avec un renvoi. */
    private static List<PdfMentions.Entity> mentionEntities(List<PersonaRow> npcRows, List<PersonaRow> enemyRows) {
        List<PdfMentions.Entity> out = new ArrayList<>();
        for (PersonaRow r : npcRows) out.add(new PdfMentions.Entity("npc-" + r.id(), r.name(), true));
        for (PersonaRow r : enemyRows) out.add(new PdfMentions.Entity("enemy-" + r.id(), r.name(), false));
        return out;
    }

    /** Titres des pages de lore : un lieu ou une faction ne doit pas passer pour le nom court d'un PNJ. */
    private List<String> loreTitles(CampaignJpaEntity campaign) {
        String loreId = campaign.getLoreId();
        if (loreId == null || loreId.isBlank()) return List.of();
        try {
            List<String> titles = new ArrayList<>();
            for (PageJpaEntity p : pageRepo.findByLoreId(Long.parseLong(loreId))) titles.add(p.getTitle());
            return titles;
        } catch (NumberFormatException e) {
            return List.of();
        }
    }

    private static List<PdfAppendices.IndexRow> indexRows(List<PersonaRow> rows, String anchorPrefix) {
        List<PdfAppendices.IndexRow> out = new ArrayList<>();
        for (PersonaRow r : rows) {
            out.add(new PdfAppendices.IndexRow(anchorPrefix + r.id(), r.name(), r.folder(), r.level()));
        }
        return out;
    }

    /**
     * Proprietes du fichier PDF (titre, auteur, sujet, mots-cles) lues par les liseuses
     * et les boutiques : openhtmltopdf les reprend du {@code <title>} et des {@code <meta>}.
     */
    private static String documentInfo(CampaignJpaEntity c, CampaignPublication pub) {
        StringBuilder m = new StringBuilder();
        m.append("<title>").append(esc(c.getName())).append("</title>\n");
        meta(m, "author", pub.author());
        meta(m, "subject", notBlank(pub.subtitle()) ? pub.subtitle() : firstLine(pub.pitch()));
        meta(m, "keywords", pub.system());
        return m.toString();
    }

    private static void meta(StringBuilder m, String name, String content) {
        if (!notBlank(content)) return;
        m.append("<meta name=\"").append(name).append("\" content=\"").append(esc(content.trim())).append("\"/>\n");
    }

    private static String firstLine(String s) {
        if (!notBlank(s)) return null;
        String line = s.strip().split("\\R", 2)[0];
        return line.length() > 200 ? line.substring(0, 199) + "…" : line;
    }

    /**
     * Couverture. Sans fiche Publication : le livret historique (titre, compteurs, description).
     * Avec : systeme en surtitre, sous-titre, illustration, ligne technique, auteur, version —
     * jamais de date d'export (un module vendu n'a pas a dater sa generation).
     */
    private void cover(StringBuilder b, Ctx ctx, CampaignJpaEntity c, CampaignPublication pub) {
        boolean published = pub.hasContent();
        if (ctx.parchment && !ctx.opt.printFriendly() && parchmentCover(b, ctx, c, pub)) return;
        PdfImage art = imageEncoder.image(pub.coverImageId(), PdfImageEncoder.ILLUSTRATION_MAX);
        if (art != null && ctx.opt.format() == PdfExportOptions.PageFormat.A4 && !ctx.opt.printFriendly()) {
            illustratedCover(b, ctx, c, pub, coverArtWithinPage(pub.coverImageId(), art));
            return;
        }
        b.append("<div class=\"cover").append(art != null ? " has-art" : "").append("\">");
        String kicker = coverKicker(ctx, pub);
        if (kicker != null) b.append("<div class=\"cover-kicker\">").append(esc(kicker)).append(DIV_CLOSE);
        b.append("<h1 class=\"cover-title\">").append(esc(c.getName())).append("</h1>");
        if (notBlank(pub.subtitle())) {
            b.append("<div class=\"cover-subtitle\">").append(esc(pub.subtitle())).append(DIV_CLOSE);
        }
        b.append("<div class=\"cover-rule\"></div>");
        if (art != null) {
            double maxH = ctx.opt.format().coverArtMaxCm;
            double widthCm = Math.min(ctx.contentWidthCm(), maxH * art.w() / art.h());
            b.append("<div class=\"cover-art\"><img style=\"width:").append(cm(widthCm))
                    .append("\" src=\"").append(art.uri()).append("\"/></div>");
        }
        String meta = published ? technicalLine(pub) : coverMeta(ctx);
        if (!meta.isEmpty()) {
            b.append("<div class=\"cover-meta\">").append(esc(meta)).append(DIV_CLOSE);
        }
        if (!ctx.gm && published) {
            b.append("<div class=\"cover-edition\">Édition joueurs</div>");
        }
        if (!published && notBlank(c.getDescription())) {
            b.append("<div class=\"cover-desc\">").append(multiline(c.getDescription())).append(DIV_CLOSE);
        }
        if (notBlank(pub.author())) {
            b.append("<div class=\"cover-author\">").append(esc(pub.author())).append(DIV_CLOSE);
        }
        if (notBlank(pub.version())) {
            b.append("<div class=\"cover-version\">Version ").append(esc(pub.version())).append(DIV_CLOSE);
        }
        b.append(DIV_CLOSE);
    }

    /**
     * Image de la couverture A4 illustree : telle quelle si elle est au format de la page ou plus
     * large (ses cotes depassent, hors page) ; recadree en hauteur si elle est plus haute que la
     * page — sinon elle deborderait sur la page 2 et masquerait le haut des credits (le moteur
     * ne rogne pas d'une page a l'autre).
     */
    private PdfImage coverArtWithinPage(String imageId, PdfImage art) {
        double page = 29.7 / 21.0;
        if ((double) art.h() / art.w() <= page) return art;
        PdfImage cropped = imageEncoder.image(imageId,
                PdfImageEncoder.Spec.of(PdfImageEncoder.ILLUSTRATION_MAX).cropped(1 / page));
        return cropped != null ? cropped : art;
    }

    /** Couverture A4 illustree : image a fond perdu et cartouche contraste, sans etirer l'image. */
    private static void illustratedCover(StringBuilder b, Ctx ctx, CampaignJpaEntity c,
                                         CampaignPublication pub, PdfImage art) {
        double scale = Math.max(21.0 / art.w(), 29.7 / art.h());
        double width = art.w() * scale, height = art.h() * scale;
        b.append(ILLUSTRATED_COVER_OPEN).append("<img class=\"cover-background\" style=\"width:")
                .append(cm(width)).append(";height:").append(cm(height))
                .append(";left:").append(cm((21.0 - width) / 2))
                .append(";top:").append(cm((29.7 - height) / 2))
                .append("\" src=\"").append(art.uri()).append("\"/>");
        coverCaption(b, ctx, c, pub, 1.0);
    }

    /**
     * Couverture illustree du theme Parchemin, a fond perdu dans TOUS les formats : l'image est
     * recadree au format de la page avant d'etre posee (une image plus haute que la page
     * deborderait sur la suivante). Faux, sans rien ecrire, s'il n'y a pas d'image exploitable.
     */
    private boolean parchmentCover(StringBuilder b, Ctx ctx, CampaignJpaEntity c, CampaignPublication pub) {
        PdfExportOptions.PageFormat f = ctx.opt.format();
        PdfImage art = imageEncoder.image(pub.coverImageId(),
                PdfImageEncoder.Spec.of(PdfImageEncoder.ILLUSTRATION_MAX).cropped(f.widthCm / f.heightCm));
        if (art == null) return false;
        b.append(ILLUSTRATED_COVER_OPEN).append("<img class=\"cover-background\" style=\"width:")
                .append(PdfFigures.len(f.widthCm)).append(";height:")
                .append(PdfFigures.len(f.heightCm - PdfFigures.PLATE_SLACK_CM))
                .append(";left:0;top:0\" src=\"").append(art.uri()).append("\"/>");
        coverCaption(b, ctx, c, pub, f.widthCm / PdfExportOptions.PageFormat.A4.widthCm);
        return true;
    }

    /** Cartouche de la couverture illustree ; {@code scale} : taille du titre rapportee au A4. */
    private static void coverCaption(StringBuilder b, Ctx ctx, CampaignJpaEntity c, CampaignPublication pub,
                                     double scale) {
        b.append("<div class=\"cover-caption\">");
        String kicker = coverKicker(ctx, pub);
        if (kicker != null) b.append("<div class=\"cover-kicker\">").append(esc(kicker)).append(DIV_CLOSE);
        int titleSize = (int) Math.round((c.getName().length() > 100 ? 20 : c.getName().length() > 60 ? 26 : 32) * scale);
        b.append("<h1 class=\"cover-title\" style=\"font-size:").append(titleSize).append("pt\">")
                .append(esc(c.getName())).append("</h1>");
        if (notBlank(pub.subtitle())) b.append("<div class=\"cover-subtitle\">").append(esc(pub.subtitle())).append(DIV_CLOSE);
        b.append("<div class=\"cover-rule\"></div>");
        String meta = technicalLine(pub);
        if (!meta.isEmpty()) b.append("<div class=\"cover-meta\">").append(esc(meta)).append(DIV_CLOSE);
        if (!ctx.gm) b.append("<div class=\"cover-edition\">Édition joueurs</div>");
        if (notBlank(pub.author())) b.append("<div class=\"cover-author\">").append(esc(pub.author())).append(DIV_CLOSE);
        if (notBlank(pub.version())) b.append("<div class=\"cover-version\">Version ").append(esc(pub.version())).append(DIV_CLOSE);
        b.append("</div></div>");
    }

    /** Surtitre : le systeme de jeu s'il est renseigne ; sinon l'intitule historique du livret. */
    private static String coverKicker(Ctx ctx, CampaignPublication pub) {
        if (notBlank(pub.system())) return pub.system();
        if (pub.hasContent()) return null;
        return ctx.gm ? "Livret de campagne" : "Livret des joueurs";
    }

    /** "Niveaux : 1 à 3 · Joueurs : 3 à 5 · Durée : 2 séances" (morceaux renseignés seulement). */
    private static String technicalLine(CampaignPublication pub) {
        List<String> parts = new ArrayList<>();
        if (notBlank(pub.levels())) parts.add("Niveaux : " + pub.levels());
        if (notBlank(pub.players())) parts.add("Joueurs : " + pub.players());
        if (notBlank(pub.duration())) parts.add("Durée : " + pub.duration());
        return String.join("  ·  ", parts);
    }

    /**
     * Page de credits (verso de couverture) : titre, auteur, version, credits et mentions
     * legales — attendue dans tout module diffuse. Absente si rien n'est renseigne.
     */
    private static void creditsPage(StringBuilder b, CampaignJpaEntity c, CampaignPublication pub) {
        if (!pub.hasCredits()) return;
        b.append("<div class=\"credits-page\"><div class=\"credits-title\">").append(esc(c.getName())).append(DIV_CLOSE);
        if (notBlank(pub.subtitle())) {
            b.append("<div class=\"credits-subtitle\">").append(esc(pub.subtitle())).append(DIV_CLOSE);
        }
        block(b, "Auteur", pub.author());
        block(b, "Version", pub.version());
        block(b, "Crédits", pub.credits());
        if (notBlank(pub.legal())) {
            b.append("<div class=\"legal\">");
            prose(b, pub.legal());
            b.append(DIV_CLOSE);
        }
        b.append(DIV_CLOSE);
    }

    /**
     * Introduction d'un module publie (ordre attendu par les MJ qui l'achetent) : page
     * technique, argument, avertissements, puis — version MJ — contexte cache, accroches et
     * structure de l'aventure. Rien si la fiche Publication est vide (livret historique).
     */
    private void introduction(Ctx ctx, CampaignJpaEntity c, CampaignPublication pub, Structure st) {
        if (!pub.hasContent()) return;
        StringBuilder b = ctx.body;
        b.append("<h1 class=\"part\" id=\"part-intro\">Introduction</h1>");
        ctx.addToc(0, "Introduction", "part-intro");
        ctx.bookmarks.append(bookmark("Introduction", "part-intro", ""));

        ctx.beginColumns();
        technicalTable(b, pub);
        String pitch = notBlank(pub.pitch()) ? pub.pitch() : c.getDescription();
        if (ctx.parchment && notBlank(pitch)) {
            b.append("<h2 class=\"section-head\">L'aventure en bref</h2>");
            lead(b, pitch, ctx.dropCapMinChars());
        } else {
            introSection(b, "L'aventure en bref", pitch);
        }
        box(b, "warning", "Avertissements de contenu", pub.contentWarnings());
        if (ctx.gm) {
            introSection(b, "Contexte pour le MJ", pub.gmBackground());
            introSection(b, "Accroches", pub.hooks());
            if (ctx.opt.includes(Section.NARRATIVE)) introSection(b, "Structure de l'aventure", structureOutline(st));
        }
        ctx.endColumns();
    }

    /** Tableau « Système / Niveaux / Joueurs / Durée » de la page technique. */
    private static void technicalTable(StringBuilder b, CampaignPublication pub) {
        if (!pub.hasTechnicalSheet()) return;
        b.append("<table class=\"stats-table tech-table\"><tbody>");
        int row = 0;
        row = techRow(b, row, "Système", pub.system());
        row = techRow(b, row, "Niveaux", pub.levels());
        row = techRow(b, row, "Joueurs", pub.players());
        techRow(b, row, "Durée", pub.duration());
        b.append(TBODY_TABLE_CLOSE);
    }

    private static int techRow(StringBuilder b, int row, String label, String value) {
        if (!notBlank(value)) return row;
        b.append(trTag(row)).append("<th>").append(esc(label)).append("</th><td>")
                .append(esc(value)).append(TD_TR_CLOSE);
        return row + 1;
    }

    /** Intertitre + texte (paragraphes, listes « - … ») ; rien si le texte est vide. */
    private static void introSection(StringBuilder b, String title, String text) {
        if (!notBlank(text)) return;
        b.append("<h2 class=\"section-head\">").append(esc(title)).append("</h2>");
        prose(b, text);
    }

    /** Plan de l'aventure : un arc par puce, suivi de ses chapitres. Null en mode plat. */
    private static String structureOutline(Structure st) {
        List<ArcJpaEntity> arcs = st.visibleArcs;
        if (arcs.isEmpty()) return null;
        if (arcs.size() == 1 && st.chaptersByArc.get(arcs.get(0).getId()).size() <= 1) return null;
        StringBuilder s = new StringBuilder();
        if (isImplicitArc(arcs)) {
            for (ChapterJpaEntity ch : st.chaptersByArc.get(arcs.get(0).getId())) {
                s.append("- ").append(ch.getName()).append('\n');
            }
            return s.toString();
        }
        for (ArcJpaEntity arc : arcs) {
            List<String> chapters = new ArrayList<>();
            for (ChapterJpaEntity ch : st.chaptersByArc.get(arc.getId())) chapters.add(ch.getName());
            s.append("- ").append(arc.getName());
            if (!chapters.isEmpty()) s.append(" : ").append(String.join(", ", chapters));
            s.append('\n');
        }
        return s.toString();
    }

    /** Ligne "3 scènes · 2 quêtes · 4 PNJ ..." de la couverture (parties non vides seulement). */
    private static String coverMeta(Ctx ctx) {
        List<String> parts = new ArrayList<>();
        if (ctx.scenes > 0) parts.add(plural(ctx.scenes, "scène", "scènes"));
        if (ctx.quests > 0) parts.add(plural(ctx.quests, "quête", "quêtes"));
        if (ctx.npcs > 0) parts.add(ctx.npcs + " PNJ");
        if (ctx.enemies > 0) parts.add(plural(ctx.enemies, "fiche de bestiaire", "fiches de bestiaire"));
        if (ctx.randomTables > 0) parts.add(plural(ctx.randomTables, "table aléatoire", "tables aléatoires"));
        if (ctx.lorePages > 0) parts.add(plural(ctx.lorePages, "page de lore", "pages de lore"));
        return String.join("  ·  ", parts);
    }

    private static String plural(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    /** Sommaire imprime : titres a gauche, numeros de page a droite (target-counter). */
    private static String tocHtml(List<TocEntry> toc) {
        if (toc.isEmpty()) return "";
        StringBuilder t = new StringBuilder();
        t.append("<div class=\"toc-page\"><h1 class=\"toc-title\">Sommaire</h1><table class=\"toc\">");
        for (TocEntry e : toc) {
            t.append("<tr class=\"lvl").append(e.level()).append("\"><td class=\"t\"><a href=\"#")
                    .append(e.anchor()).append("\">").append(esc(e.title()))
                    .append("</a></td><td class=\"p\"><a href=\"#").append(e.anchor())
                    .append("\"></a></td></tr>");
        }
        t.append("</table></div>");
        return t.toString();
    }

    // ----- Structure narrative : arcs -> chapitres (ou quetes fusionnees) -> scenes -----

    private void narrative(Ctx ctx, Structure st) {
        List<ArcJpaEntity> arcs = st.visibleArcs;
        if (arcs.isEmpty()) return;

        // Mode plat (miroir de l'UI Niveau 0) : 1 arc linéaire d'UN SEUL chapitre, tous deux
        // VIDES (créés d'office) → on masque les niveaux Arc/Chapitre et on présente les
        // scènes À PLAT. Un arc ou un chapitre écrit (méthode guidée…) garde ses en-têtes.
        if (arcs.size() == 1 && arcs.get(0).getType() != ArcType.HUB) {
            List<ChapterJpaEntity> only = st.chaptersByArc.get(arcs.get(0).getId());
            if (only.size() == 1 && isBare(arcs.get(0)) && isBare(only.get(0))) {
                narrativeFlat(ctx, st, arcs.get(0), only.get(0));
                return;
            }
        }

        // Arc cree d'office, que l'auteur n'a jamais vu (miroir de l'UI) : ses chapitres sont
        // imprimes directement sous la partie, sans titre ni entree de sommaire « Arc principal ».
        ctx.implicitArc = isImplicitArc(arcs);

        // Parchemin : la planche du premier arc precede le titre de la partie (qui, sinon,
        // resterait seul sur sa page).
        Gallery firstArc = gallery(arcs.get(0));
        String firstOpener = ctx.parchment ? openerId(ctx, firstArc) : null;
        boolean plate = firstOpener != null && plate(ctx, firstOpener, firstArc.placement(firstOpener), true);
        ctx.body.append("<h1 class=\"part\" id=\"part-narrative\">Structure narrative</h1>");
        ctx.addToc(0, "Structure narrative", ANCHOR_PART_NARRATIVE);
        narrativeBookmarks(ctx, st, arcs);

        ctx.beginColumns();
        ctx.markPageTop();
        for (int i = 0; i < arcs.size(); i++) {
            arcSection(ctx, st, arcs.get(i), plate && i == 0);
        }
        ctx.endColumns();
    }

    /**
     * Arc cree d'office : le seul arc visible, lineaire, vide de texte et encore a son nom par
     * defaut (meme regle que {@link ImplicitArc} et que {@code implicitArc} cote front). Un arc
     * que l'auteur a nomme lui-meme garde son titre.
     */
    static boolean isImplicitArc(List<ArcJpaEntity> visibleArcs) {
        if (visibleArcs.size() != 1) return false;
        ArcJpaEntity arc = visibleArcs.get(0);
        return arc.getType() != ArcType.HUB && isBare(arc) && ImplicitArc.isDefaultName(arc.getName());
    }

    /** Aucun contenu d'ecriture dans l'arc (son nom ne compte pas : « Arc principal » est cree d'office). */
    static boolean isBare(ArcJpaEntity arc) {
        return allBlank(arc.getDescription(), arc.getThemes(), arc.getStakes(), arc.getRewards(),
                arc.getResolution(), arc.getGmNotes(), arc.getHiddenTruth(), arc.getHooks())
                && isEmpty(arc.getIllustrationImageIds());
    }

    /** Aucun contenu d'ecriture dans le chapitre (son nom ne compte pas : « Chapitre 1 » est cree d'office). */
    static boolean isBare(ChapterJpaEntity ch) {
        return allBlank(ch.getDescription(), ch.getPlayerObjectives(), ch.getNarrativeStakes(), ch.getGmNotes())
                && isEmpty(ch.getIllustrationImageIds());
    }

    private static boolean allBlank(String... values) {
        for (String v : values) if (notBlank(v)) return false;
        return true;
    }

    private static boolean isEmpty(List<String> list) {
        return list == null || list.isEmpty();
    }

    /** Arborescence des signets Arc -> Chapitre pour la partie narrative complete (mode non plat). */
    private void narrativeBookmarks(Ctx ctx, Structure st, List<ArcJpaEntity> arcs) {
        StringBuilder arcBms = new StringBuilder();
        for (ArcJpaEntity arc : arcs) {
            StringBuilder chBms = new StringBuilder();
            for (ChapterJpaEntity ch : st.chaptersByArc.get(arc.getId())) {
                chBms.append(bookmark(ch.getName(), "ch-" + ch.getId(), ""));
            }
            // Arc cree d'office : ses chapitres sont des signets directs de la partie.
            if (ctx.implicitArc) arcBms.append(chBms);
            else arcBms.append(bookmark(arc.getName(), "arc-" + arc.getId(), chBms.toString()));
        }
        ctx.bookmarks.append(bookmark("Structure narrative", ANCHOR_PART_NARRATIVE, arcBms.toString()));
    }

    /**
     * Un arc complet : en-tete + champs + tous ses chapitres.
     *
     * @param plateDone la planche pleine page de cet arc a deja ete posee (avant le titre de la partie)
     */
    private void arcSection(Ctx ctx, Structure st, ArcJpaEntity arc, boolean plateDone) {
        StringBuilder b = ctx.body;
        if (!ctx.implicitArc) ctx.addToc(1, arc.getName(), "arc-" + arc.getId());
        String opener = plateDone ? openerId(ctx, gallery(arc)) : arcOpener(ctx, st, arc);
        boolean top = ctx.atPageTop();
        int arcStart = b.length();
        b.append("<div class=\"arc\">");
        // Arc cree d'office : pas de titre « Arc principal », ses chapitres suivent directement.
        if (!ctx.implicitArc) {
            b.append("<h2 class=\"arc-head\" id=\"arc-").append(arc.getId()).append("\">")
                    .append("<span class=\"eyebrow eyebrow-light\">Arc</span>")
                    .append(esc(arc.getName())).append("</h2>");
        }
        if (top) ctx.markPageTop();
        int fieldsStart = b.length();
        arcFields(ctx, arc, opener);
        balanceArcIntro(ctx, st, arc, arcStart, fieldsStart);

        // Une image « fondue en bas de page » se dessine sous la fin du chapitre ou de
        // l'arc ; son emplacement est hors du flux en colonnes, donc hors du bloc de l'arc.
        boolean open = true;
        boolean faded = false;
        for (ChapterJpaEntity ch : st.chaptersByArc.get(arc.getId())) {
            if (!open) b.append("<div class=\"arc\">");
            open = true;
            faded = false;
            chapterSection(ctx, st, ch);
            String fade = fadeBottomId(ctx, gallery(ch));
            if (fade != null && !ctx.unfaded.contains(fade)) {
                b.append(DIV_CLOSE);
                open = false;
                faded = true;
                fadeBottom(ctx, fade);
            }
        }
        String arcFade = fadeBottomId(ctx, gallery(arc));
        // Deux images fondues ne se suivent pas sur la meme fin de page : celle de l'arc cede, et
        // comme celle qui n'a pas la place, elle reste une image ordinaire en fin d'arc.
        boolean arcFaded = arcFade != null && !faded && !ctx.unfaded.contains(arcFade);
        if (arcFade != null && !arcFaded) {
            if (!open) b.append("<div class=\"arc\">");
            open = true;
            figure(ctx, image(ctx, arcFade), imageEncoder.caption(arcFade));
        }
        if (arcFaded && open) fadeMark(ctx);
        if (open) b.append(DIV_CLOSE);
        if (arcFaded) fadeBottom(ctx, arcFade);
    }

    /**
     * Image de la galerie destinee au bas de la derniere page (theme Parchemin, hors impression),
     * ou null. Elle quitte sa place habituelle en tete : fondue si la place s'y prete, sinon
     * image ordinaire a la fin du chapitre ou de l'arc.
     */
    private String fadeBottomId(Ctx ctx, Gallery gallery) {
        if (!ctx.parchment || ctx.opt.printFriendly()) return null;
        for (String id : gallery.ids()) {
            if (gallery.placement(id) == ImagePlacement.FADE_BOTTOM && image(ctx, id) != null) return id;
        }
        return null;
    }

    /** La galerie sans l'image a fondre en bas de page (dessinee apres la pagination, pas dans le texte). */
    private List<String> plain(Ctx ctx, Gallery gallery) {
        return without(gallery.ids(), fadeBottomId(ctx, gallery));
    }

    /**
     * Illustrations d'un arc, d'un chapitre ou d'une quete, avec le placement que l'auteur a
     * choisi pour certaines ({@link ImagePlacement}). Le theme classique n'en tient pas compte.
     */
    private record Gallery(List<String> ids, Map<String, String> placements) {
        ImagePlacement placement(String imageId) {
            return ImagePlacement.of(placements, imageId);
        }
    }

    private static Gallery gallery(List<String> ids, Map<String, String> placements) {
        return new Gallery(ids != null ? ids : List.of(), placements != null ? placements : Map.of());
    }

    private static Gallery gallery(ArcJpaEntity arc) {
        return gallery(arc.getIllustrationImageIds(), arc.getIllustrationPlacements());
    }

    private static Gallery gallery(ChapterJpaEntity chapter) {
        return gallery(chapter.getIllustrationImageIds(), chapter.getIllustrationPlacements());
    }

    private static Gallery gallery(QuestJpaEntity quest) {
        return gallery(quest.getIllustrationImageIds(), quest.getIllustrationPlacements());
    }

    /**
     * Image d'ouverture d'une galerie (theme Parchemin) : la premiere que l'auteur a placee en
     * ouverture (bandeau, pleine page, fondue en haut) ; a defaut, la premiere laissee en
     * automatique. Une image « dans le texte » ou « fondue en bas de page » n'ouvre jamais.
     */
    private String openerId(Ctx ctx, Gallery gallery) {
        String auto = null;
        for (String id : gallery.ids()) {
            switch (gallery.placement(id)) {
                case BANNER, FULL_PAGE, FADE_TOP -> {
                    if (image(ctx, id) != null) return id;
                }
                case AUTO -> {
                    if (auto == null) auto = id;
                }
                default -> { /* dans le texte, ou en bas de la derniere page */ }
            }
        }
        return auto;
    }

    /**
     * Pose l'ouverture choisie, hors colonnes : planche pleine page si l'auteur l'a demandee
     * (ou, en automatique, pour l'image en hauteur d'un arc), sinon bandeau — fondu en haut de
     * page s'il l'a demande. Vrai si c'est une planche : la suite commence en haut d'une page.
     */
    private boolean open(Ctx ctx, String imageId, PdfImage img, ImagePlacement placement, boolean arc) {
        if (plate(ctx, imageId, placement, arc)) return true;
        banner(ctx, imageId, img, arc, placement == ImagePlacement.FADE_TOP);
        return false;
    }

    /** Repere en fin de texte, dans le flux : sa position dira ou le texte s'arrete (colonne et hauteur). */
    private static void fadeMark(Ctx ctx) {
        ctx.fadeMark = "fade-mark-" + ctx.fades.size();
        ctx.body.append("<div class=\"fade-mark\" id=\"").append(ctx.fadeMark).append("\"></div>");
    }

    /** Emplacement d'une image fondue en bas de page : marque la fin du texte, la suite commence une page. */
    private void fadeBottom(Ctx ctx, String imageId) {
        PdfImage img = image(ctx, imageId);
        ctx.endColumns();
        String anchor = "fade-bottom-" + ctx.fades.size();
        ctx.body.append("<div class=\"fade-slot fade-bottom\" id=\"").append(anchor).append("\"></div>");
        ctx.fades.add(new FadeSlot(anchor, ctx.fadeMark, imageId, PdfBrushFade.Edge.TOP, (double) img.h() / img.w()));
        ctx.fadeMark = null;
        ctx.beginColumns();
        ctx.markPageTop();
    }

    /**
     * Emplacement d'un bandeau d'ouverture fondu : un vide de la hauteur de l'image, en haut d'une
     * page ; l'image y est dessinee apres la pagination, a fond perdu en haut et sur les cotes,
     * son bord inferieur perdu dans le parchemin.
     */
    private void fadeTop(Ctx ctx, String imageId, PdfImage img) {
        PdfExportOptions.PageFormat f = ctx.opt.format();
        boolean fresh = !ctx.atPageTop();
        ctx.endColumns();
        double height = Math.min(f.widthCm * img.h() / img.w(), f.heightCm * BANNER_MAX_HEIGHT_RATIO);
        // Le titre remonte un peu dans le bas du fondu, ou l'image a deja disparu.
        double slot = height * 0.86 - f.marginTopCm;
        String anchor = "fade-top-" + ctx.fades.size();
        ctx.body.append("<div class=\"fade-slot fade-top").append(fresh ? " fresh" : "").append("\" id=\"")
                .append(anchor).append("\" style=\"height:").append(PdfFigures.len(slot)).append("\"></div>");
        ctx.fades.add(new FadeSlot(anchor, null, imageId, PdfBrushFade.Edge.BOTTOM, (double) img.h() / img.w()));
    }

    /**
     * Theme Parchemin, deux colonnes : quand le premier chapitre de l'arc s'ouvre sur un bandeau
     * pleine largeur, le texte de l'arc qui le precede est reparti sur deux colonnes de meme
     * hauteur. Le moteur n'equilibre pas les colonnes : sans cela, ce texte court resterait dans
     * la colonne de gauche, la droite vide au-dessus du bandeau.
     */
    private void balanceArcIntro(Ctx ctx, Structure st, ArcJpaEntity arc, int arcStart, int fieldsStart) {
        StringBuilder b = ctx.body;
        List<ChapterJpaEntity> chapters = st.chaptersByArc.get(arc.getId());
        if (!ctx.parchment || !ctx.columns || b.length() == fieldsStart || chapters.isEmpty()
                || chapterOpenerId(ctx, chapters.get(0), st) == null) {
            return;
        }
        String balanced = PdfFigures.balanced(b.substring(fieldsStart), ctx.measure());
        if (balanced == null) return;
        String head = b.substring(arcStart + "<div class=\"arc\">".length(), fieldsStart);
        b.setLength(arcStart);
        ctx.endColumns();
        b.append("<div class=\"arc arc-intro\">").append(head).append(balanced).append(DIV_CLOSE);
        ctx.beginColumns();
        b.append("<div class=\"arc\">");
        // Le bandeau du chapitre commence quand meme une page : sous ce texte ET un bandeau, il ne
        // resterait qu'un bas de page trop court pour un bloc insecable (cf. BANNER_MAX_HEIGHT_RATIO).
    }

    // ----- Ouvertures illustrees (theme Parchemin) -----

    private static String first(List<String> ids) {
        return isEmpty(ids) ? null : ids.get(0);
    }

    /** La liste sans l'image deja utilisee en ouverture ({@code used} nul : la liste telle quelle). */
    private static List<String> without(List<String> ids, String used) {
        if (used == null || ids == null || !ids.contains(used)) return ids;
        List<String> rest = new ArrayList<>(ids);
        rest.remove(used);
        return rest;
    }

    /** Illustration preparee une seule fois par export (elle est mesuree avant d'etre placee). */
    private PdfImage image(Ctx ctx, String imageId) {
        if (imageId == null) return null;
        return ctx.images.computeIfAbsent(imageId,
                id -> imageEncoder.image(id, ctx.imageSpec(PdfImageEncoder.ILLUSTRATION_MAX)));
    }

    /**
     * Planche pleine page (hors mode impression, pour une image en hauteur proche du format de
     * la page) : ecrite hors colonnes, la suite reprend en haut de la page suivante. Faux, sans
     * rien ecrire, si l'image ne s'y prete pas.
     */
    private boolean plate(Ctx ctx, String imageId, ImagePlacement placement, boolean arc) {
        PdfExportOptions.PageFormat f = ctx.opt.format();
        PdfImage img = image(ctx, imageId);
        if (img == null || ctx.opt.printFriendly()) return false;
        // Demandee par l'auteur : quelle que soit la forme de l'image (elle est recadree). En
        // automatique : seulement pour un arc, et une image en hauteur proche du format de la page.
        boolean wanted = placement == ImagePlacement.FULL_PAGE
                || (placement == ImagePlacement.AUTO && arc && PdfFigures.plateShaped(img, f));
        if (!wanted) return false;
        PdfImage cropped = imageEncoder.image(imageId,
                PdfImageEncoder.Spec.of(PdfImageEncoder.ILLUSTRATION_MAX).cropped(f.widthCm / f.heightCm));
        if (cropped == null) return false;
        ctx.endColumns();
        ctx.body.append(PdfFigures.plate(cropped, f, imageEncoder.caption(imageId)));
        return true;
    }

    /**
     * Bandeau pleine largeur, hors colonnes. Un arc commence toujours une page ; un chapitre ou
     * une quete seulement en deux colonnes (sur une colonne, le bandeau suit simplement le texte)
     * — et jamais quand seul un titre precede, deja en haut de page.
     */
    private void banner(Ctx ctx, String imageId, PdfImage img, boolean arc, boolean fadeTop) {
        // Jamais fondu en mode impression : une image a fond perdu coute de l'encre.
        if (fadeTop && !ctx.opt.printFriendly()) {
            fadeTop(ctx, imageId, img);
            return;
        }
        boolean fresh = (arc || ctx.columns) && !ctx.atPageTop();
        ctx.endColumns();
        ctx.body.append(PdfFigures.banner(img, ctx.opt.format().contentWidthCm(),
                ctx.textHeightCm() * BANNER_MAX_HEIGHT_RATIO, imageEncoder.caption(imageId), fresh));
    }

    /**
     * Ouverture d'un arc (theme Parchemin) : sa premiere illustration en planche pleine page ou,
     * a defaut, en bandeau. Rend l'identifiant de l'image utilisee (elle ne sera pas repetee
     * dans le texte), ou null.
     */
    private String arcOpener(Ctx ctx, Structure st, ArcJpaEntity arc) {
        if (!ctx.parchment) return null;
        Gallery gallery = gallery(arc);
        String id = openerId(ctx, gallery);
        PdfImage img = image(ctx, id);
        if (img == null) {
            // Arc sans image ni texte dont le premier chapitre s'ouvre sur un bandeau : son titre
            // l'accompagne en haut de la nouvelle page, au lieu de rester seul au bas de la precedente.
            List<ChapterJpaEntity> chapters = st.chaptersByArc.get(arc.getId());
            if (!ctx.atPageTop() && !hasGmText(ctx, arc) && !chapters.isEmpty()
                    && chapterOpenerId(ctx, chapters.get(0), st) != null) {
                ctx.endColumns();
                ctx.body.append(PdfFigures.PAGE_BREAK);
                ctx.beginColumns();
                ctx.markPageTop();
            }
            return null;
        }
        boolean plate = open(ctx, id, img, gallery.placement(id), true);
        ctx.beginColumns();
        if (plate) ctx.markPageTop();
        return id;
    }

    /** L'arc a-t-il du texte a lui dans cette edition (tous ses champs sont reserves au MJ) ? */
    private static boolean hasGmText(Ctx ctx, ArcJpaEntity arc) {
        return ctx.gm && !allBlank(arc.getDescription(), arc.getThemes(), arc.getStakes(), arc.getRewards(),
                arc.getResolution(), arc.getGmNotes(), arc.getHiddenTruth(), arc.getHooks());
    }

    /** Image d'ouverture d'un chapitre : celle de sa galerie, sinon celle de la quete fusionnee. */
    private String chapterOpenerId(Ctx ctx, ChapterJpaEntity ch, Structure st) {
        String id = openerId(ctx, gallery(ch));
        if (image(ctx, id) != null) return id;
        QuestJpaEntity fused = st.questByContainerChapter.get(ch.getId());
        id = fused != null ? openerId(ctx, gallery(fused)) : null;
        return image(ctx, id) != null ? id : null;
    }

    /** Placement choisi pour l'image d'ouverture d'un chapitre (galerie du chapitre, sinon de sa quete). */
    private static ImagePlacement chapterOpenerPlacement(ChapterJpaEntity ch, Structure st, String imageId) {
        Gallery own = gallery(ch);
        if (own.ids().contains(imageId)) return own.placement(imageId);
        QuestJpaEntity fused = st.questByContainerChapter.get(ch.getId());
        return fused != null ? gallery(fused).placement(imageId) : ImagePlacement.AUTO;
    }

    /** Champs d'un arc ; tout est reserve au MJ (synopsis, enjeux, resolution...) sauf les illustrations. */
    private void arcFields(Ctx ctx, ArcJpaEntity arc, String openerId) {
        illustrations(ctx, without(plain(ctx, gallery(arc)), openerId));
        ctx.opening(arc.getDescription());
        ctx.gmBox(CSS_SECRET, "Histoire cachée", arc.getHiddenTruth());
        ctx.gmBlock("Accroches", arc.getHooks());
        ctx.gmBlock(LABEL_THEMES, arc.getThemes());
        ctx.gmBlock(LABEL_ENJEUX, arc.getStakes());
        ctx.gmBlock(LABEL_RECOMPENSES, arc.getRewards());
        ctx.gmBlock(LABEL_RESOLUTION, arc.getResolution());
        ctx.gmBox(CSS_SECRET, LABEL_NOTES_MJ, arc.getGmNotes());
    }

    /** Un chapitre narratif complet (dans son arc) : en-tete + champs (fusionnes ou non) + scenes. */
    private void chapterSection(Ctx ctx, Structure st, ChapterJpaEntity ch) {
        StringBuilder b = ctx.body;
        QuestJpaEntity fused = st.questByContainerChapter.get(ch.getId());
        // Sous un arc cree d'office, le chapitre remonte d'un niveau dans le sommaire.
        ctx.addToc(ctx.implicitArc ? 1 : 2, ch.getName(), "ch-" + ch.getId());
        // Parchemin : un chapitre illustre s'ouvre sur un bandeau pleine largeur (ou, si l'auteur
        // l'a choisi, sur une planche ou un bandeau fondu). L'ouverture sort du flux en colonnes,
        // donc de l'arc, qui reprend aussitot apres.
        String opener = ctx.parchment ? chapterOpenerId(ctx, ch, st) : null;
        if (opener != null) {
            boolean top = ctx.atPageTop();
            b.append(DIV_CLOSE);
            if (top) ctx.markPageTop();
            boolean plate = open(ctx, opener, image(ctx, opener), chapterOpenerPlacement(ch, st, opener), false);
            ctx.beginColumns();
            b.append("<div class=\"arc\">");
            if (plate) ctx.markPageTop();
        }
        b.append("<div class=\"chapter\"><div class=\"chapter-head\" id=\"ch-").append(ch.getId()).append("\">")
                .append("<span class=\"eyebrow\">").append(fused != null ? "Quête" : "Chapitre").append(SPAN_CLOSE)
                .append(esc(ch.getName())).append(DIV_CLOSE);
        chapterFields(ctx, ch, fused, st, opener);

        for (SceneJpaEntity sc : st.scenesByChapter.get(ch.getId())) {
            scene(ctx, sc, st, SCENE_IN_CHAPTER);
            ctx.scenes++;
        }
        // L'image destinee au bas de la derniere page — un repere a la fin du texte (il dit
        // dans quelle colonne et a quelle hauteur le texte s'arrete), ou l'image ordinaire quand la
        // premiere passe a montre que la place manque.
        String fade = fadeBottomId(ctx, gallery(ch));
        if (fade != null && ctx.unfaded.contains(fade)) figure(ctx, image(ctx, fade), imageEncoder.caption(fade));
        else if (fade != null) fadeMark(ctx);
        b.append(DIV_CLOSE);
    }

    /**
     * Champs d'un chapitre ; si une quete est FUSIONNEE dessus (chapitre-conteneur), ses
     * champs sont integres au meme bloc — conditions de deblocage comprises — en dedupliquant
     * les textes identiques (les quetes converties du legacy dupliquent le chapitre).
     */
    private void chapterFields(Ctx ctx, ChapterJpaEntity ch, QuestJpaEntity fused, Structure st, String openerId) {
        illustrations(ctx, without(plain(ctx, gallery(ch)), openerId));
        if (fused == null) {
            ctx.opening(ch.getDescription());
            block(ctx.body, LABEL_OBJECTIFS_JOUEURS, ch.getPlayerObjectives());
            ctx.gmBlock(LABEL_ENJEUX_NARRATIFS, ch.getNarrativeStakes());
            ctx.gmBox(CSS_SECRET, LABEL_NOTES_MJ, ch.getGmNotes());
            return;
        }
        illustrations(ctx, without(fused.getIllustrationImageIds(), openerId));
        ctx.opening(mergeField(ch.getDescription(), fused.getDescription()));
        ctx.gmBlock(LABEL_CONDITIONS, renderPrerequisites(fused.getPrerequisites(), st.questNames));
        if (ctx.gm) blockHtml(ctx.body, LABEL_NOEUDS, questNodeItems(fused, st));
        block(ctx.body, LABEL_OBJECTIFS_JOUEURS, mergeField(ch.getPlayerObjectives(), fused.getPlayerObjectives()));
        ctx.gmBlock(LABEL_ENJEUX_NARRATIFS, mergeField(ch.getNarrativeStakes(), fused.getNarrativeStakes()));
        ctx.gmBox(CSS_SECRET, LABEL_NOTES_MJ, mergeField(ch.getGmNotes(), fused.getGmNotes()));
    }

    /** Deux sources pour un meme champ : garde la non-vide, ou les deux si differentes. */
    private static String mergeField(String chapterValue, String questValue) {
        if (!notBlank(chapterValue)) return questValue;
        if (!notBlank(questValue)) return chapterValue;
        if (chapterValue.trim().equals(questValue.trim())) return chapterValue;
        return chapterValue + "\n\n" + questValue;
    }

    /**
     * Mode plat : scènes présentées sous « Scènes », sans en-têtes Arc/Chapitre. Le contenu
     * narratif éventuel des niveaux masqués reste affiché en intro ({@code block} ignore les
     * valeurs vides → en pratique rien n'apparaît pour un arc/chapitre auto-créés et vides).
     */
    private void narrativeFlat(Ctx ctx, Structure st, ArcJpaEntity arc, ChapterJpaEntity ch) {
        StringBuilder b = ctx.body;
        b.append("<h1 class=\"part\" id=\"part-narrative\">Scènes</h1>");
        ctx.addToc(0, "Scènes", ANCHOR_PART_NARRATIVE);

        ctx.beginColumns();
        arcFields(ctx, arc, null);
        chapterFields(ctx, ch, st.questByContainerChapter.get(ch.getId()), st, null);

        StringBuilder scBms = new StringBuilder();
        for (SceneJpaEntity sc : st.scenesByChapter.get(ch.getId())) {
            ctx.addToc(1, sc.getName(), "scene-" + sc.getId());
            scBms.append(bookmark(sc.getName(), "scene-" + sc.getId(), ""));
            scene(ctx, sc, st, List.of());
            ctx.scenes++;
        }
        ctx.bookmarks.append(bookmark("Scènes", ANCHOR_PART_NARRATIVE, scBms.toString()));
        ctx.endColumns();
    }

    /**
     * Une scene. Version joueurs : seuls le contexte (lieu, moment), l'ambiance, le texte a
     * lire, les illustrations et les cartes restent — resume, secrets, consequences, sorties
     * et combats sont reserves au MJ.
     */
    private void scene(Ctx ctx, SceneJpaEntity sc, Structure st, List<String> wrappers) {
        StringBuilder b = ctx.body;
        Gallery gallery = gallery(sc);
        // Parchemin : une image que l'auteur a placee en ouverture de la scene (bandeau, pleine page,
        // fondue en haut) sort du flux en colonnes, donc des blocs qui entourent la scene.
        String opener = ctx.parchment ? explicitOpenerId(ctx, gallery) : null;
        if (opener != null) {
            boolean top = ctx.atPageTop();
            closeWrappers(ctx, wrappers);
            if (top) ctx.markPageTop();
            boolean plate = open(ctx, opener, image(ctx, opener), gallery.placement(opener), false);
            ctx.beginColumns();
            openWrappers(ctx, wrappers);
            if (plate) ctx.markPageTop();
        }
        // La premiere illustration laissee en automatique, si le texte suffit a l'habiller, flotte en tete de scene.
        String leadId = ctx.parchment ? firstAutomatic(gallery) : null;
        PdfFigures.Lead lead = sceneLead(ctx, sc, leadId);
        b.append("<div class=\"scene\">");
        lead.open();
        // L'ancre est sur le titre, pas sur le bloc : quand le bloc commence au bas d'une colonne et
        // que son titre passe a la page suivante, c'est la page du titre qu'un renvoi doit annoncer.
        b.append("<div class=\"scene-head\" id=\"scene-").append(sc.getId()).append("\">")
                .append("<span class=\"eyebrow\">Scène</span>")
                .append(esc(sc.getName())).append(DIV_CLOSE);
        sceneMeta(b, sc);
        lead.figure();
        ctx.gmBlock("Résumé", sc.getDescription());
        if (ctx.gm) lead.after(sc.getDescription());
        ctx.gmBlock("Utilité", sc.getPurpose());
        if (ctx.gm) lead.after(sc.getPurpose());
        block(b, "Ambiance", sc.getAtmosphere(), "ambiance");
        lead.after(sc.getAtmosphere());
        lead.close();
        box(b, "readaloud", "À lire aux joueurs", sc.getPlayerNarration());
        ctx.gmBox(CSS_SECRET, "Notes secrètes MJ", sc.getGmSecretNotes());
        ctx.gmBlock("Choix et conséquences", sc.getChoicesConsequences());
        if (ctx.gm) blockHtml(b, "Sorties", sceneBranchItems(sc.getBranches(), st));
        // Combat : difficulte + ennemis de la rencontre (fiches du bestiaire en renvoi
        // « p. N » + texte libre) dans le meme encadre rouge.
        combatBox(ctx, "Combat", sc.getCombatDifficulty(), sc.getEnemyIds(), sc.getEnemies(), sc.getTactics(), st);
        illustrations(ctx, without(without(plain(ctx, gallery), opener), lead.used() ? leadId : null));
        if (ctx.maps != null) {
            mapLinks(ctx, sc);
        } else {
            sceneBattlemaps(ctx, sc);
        }
        rooms(ctx, sc, st);
        // Image destinee au bas de la page ou la scene se termine : repere de fin de texte, ou image
        // ordinaire quand la premiere passe a montre que la place manque.
        String fade = fadeBottomId(ctx, gallery);
        boolean faded = fade != null && !ctx.unfaded.contains(fade);
        if (fade != null && !faded) figure(ctx, image(ctx, fade), imageEncoder.caption(fade));
        else if (faded) fadeMark(ctx);
        b.append(DIV_CLOSE);
        if (faded) {
            // L'emplacement est hors colonnes ; la suite du chapitre reprend sur une nouvelle page.
            closeWrappers(ctx, wrappers);
            fadeBottom(ctx, fade);
            openWrappers(ctx, wrappers);
            ctx.markPageTop();
        }
    }

    /** Blocs qui entourent une scene dans la narration (arc et chapitre), une quete libre, ou aucun (mode plat). */
    private static final List<String> SCENE_IN_CHAPTER = List.of("arc", "chapter");
    private static final List<String> SCENE_IN_QUEST = List.of("chapter");

    private static void closeWrappers(Ctx ctx, List<String> wrappers) {
        for (int i = 0; i < wrappers.size(); i++) ctx.body.append(DIV_CLOSE);
    }

    private static void openWrappers(Ctx ctx, List<String> wrappers) {
        for (String cssClass : wrappers) ctx.body.append("<div class=\"").append(cssClass).append("\">");
    }

    /** Premiere image que l'auteur a explicitement placee en ouverture (bandeau, pleine page, fondue en haut), ou null. */
    private String explicitOpenerId(Ctx ctx, Gallery gallery) {
        for (String id : gallery.ids()) {
            switch (gallery.placement(id)) {
                case BANNER, FULL_PAGE, FADE_TOP -> {
                    if (image(ctx, id) != null) return id;
                }
                default -> { /* automatique, dans le texte ou en bas de page : pas une ouverture */ }
            }
        }
        return null;
    }

    private static String firstAutomatic(Gallery gallery) {
        for (String id : gallery.ids()) {
            if (gallery.placement(id) == ImagePlacement.AUTO) return id;
        }
        return null;
    }

    private static Gallery gallery(SceneJpaEntity scene) {
        return gallery(scene.getIllustrationImageIds(), scene.getIllustrationPlacements());
    }

    /** Image habillee en tete de scene (theme Parchemin), ou {@link PdfFigures.Lead#NONE}. */
    private PdfFigures.Lead sceneLead(Ctx ctx, SceneJpaEntity sc, String id) {
        if (!ctx.parchment || id == null) return PdfFigures.Lead.NONE;
        List<String> texts = new ArrayList<>();
        if (ctx.gm) {
            texts.add(sc.getDescription());
            texts.add(sc.getPurpose());
        }
        texts.add(sc.getAtmosphere());
        return PdfFigures.lead(ctx.body, image(ctx, id), imageEncoder.caption(id), ctx.measure(), texts);
    }

    /**
     * Contexte : lieu et moment en une ligne italique sous le titre (comme le sous-titre
     * d'une rencontre dans un livre de JdR) ; repli en champs normaux si le texte est
     * long/multiligne.
     */
    private void sceneMeta(StringBuilder b, SceneJpaEntity sc) {
        if (isMetaShort(sc.getLocation()) && isMetaShort(sc.getTiming())
                && (notBlank(sc.getLocation()) || notBlank(sc.getTiming()))) {
            List<String> meta = new ArrayList<>();
            if (notBlank(sc.getLocation())) meta.add(sc.getLocation().trim());
            if (notBlank(sc.getTiming())) meta.add(sc.getTiming().trim());
            b.append("<div class=\"scene-meta\">").append(esc(String.join("  —  ", meta))).append(DIV_CLOSE);
        } else {
            block(b, "Lieu", sc.getLocation());
            block(b, "Moment", sc.getTiming());
        }
    }

    /** Annexe Cartes demandee : la scene renvoie a ses cartes pleine page (« p. N »). */
    private static void mapLinks(Ctx ctx, SceneJpaEntity sc) {
        List<String> items = new ArrayList<>();
        String prefix = "map-" + sc.getId() + "-";
        for (PdfAppendices.MapPage p : ctx.maps.getOrDefault(sc.getId(), List.of())) {
            if (p.anchor().startsWith(prefix)) items.add(xref(p.anchor(), p.title()) + " " + pageRef(p.anchor()));
        }
        blockHtml(ctx.body, "Cartes", items);
    }

    /**
     * Battlemaps (images uniquement ; les videos ne sont pas rendables en PDF). Le libellé
     * de la variante (Jour/Nuit…) est rendu en légende sous l'image.
     */
    private void sceneBattlemaps(Ctx ctx, SceneJpaEntity sc) {
        if (sc.getBattlemaps() == null) return;
        for (var bm : sc.getBattlemaps()) {
            PdfImage battlemap = imageEncoder.fileImage(bm.mediaFileId());
            if (battlemap == null) continue;
            String caption = bm.label() == null || bm.label().isBlank()
                    ? "Battlemap" : "Battlemap — " + bm.label();
            illustration(ctx, battlemap, caption);
        }
    }

    /**
     * Pieces explorables de la scene (donjon, crypte...) — sous-blocs ambres. Version joueurs :
     * nom, plan et illustrations seulement.
     */
    private void rooms(Ctx ctx, SceneJpaEntity sc, Structure st) {
        StringBuilder b = ctx.body;
        if (sc.getRooms() == null || sc.getRooms().isEmpty()) return;
        List<Room> rooms = new ArrayList<>(sc.getRooms());
        rooms.sort(java.util.Comparator.comparingInt(Room::getOrder));
        Map<String, String> roomNames = new HashMap<>();
        for (Room r : rooms) roomNames.put(r.getId(), r.getName());

        for (Room r : rooms) {
            b.append("<div class=\"room\"><div class=\"room-head\"><span class=\"eyebrow\">Pièce");
            if (r.getFloor() != null) b.append(" · Étage ").append(r.getFloor());
            b.append(SPAN_CLOSE).append(esc(r.getName())).append(DIV_CLOSE);
            ctx.gmBlock(LABEL_DESCRIPTION, r.getDescription());
            combatBox(ctx, "Ennemis", null, r.getEnemyIds(), r.getEnemies(), null, st);
            ctx.gmBlock("Butin", r.getLoot());
            ctx.gmBlock("Pièges", r.getTraps());
            ctx.gmBox(CSS_SECRET, LABEL_NOTES_MJ, r.getGmNotes());
            roomMap(ctx, sc, r);
            illustrations(ctx, r.getIllustrationImageIds());
            if (ctx.gm && r.getBranches() != null && !r.getBranches().isEmpty()) {
                List<String> parts = new ArrayList<>();
                for (RoomBranch br : r.getBranches()) {
                    parts.add(branchLine(roomNames.getOrDefault(br.targetRoomId(), "?"),
                            br.label(), null, br.condition()));
                }
                block(b, "Sorties", joinAsList(parts));
            }
            b.append(DIV_CLOSE);
        }
    }

    /** Plan d'une piece : en annexe pleine page si demandee (renvoi), sinon en illustration. */
    private void roomMap(Ctx ctx, SceneJpaEntity sc, Room r) {
        if (ctx.maps != null) {
            String anchor = PdfAppendices.roomMapAnchor(sc.getId(), r.getId());
            boolean inAnnex = ctx.maps.getOrDefault(sc.getId(), List.of()).stream()
                    .anyMatch(p -> p.anchor().equals(anchor));
            if (inAnnex) blockHtml(ctx.body, "Plan", List.of("carte en annexe " + pageRef(anchor)));
            return;
        }
        PdfImage map = imageEncoder.image(r.getMapImageId(), PdfImageEncoder.ILLUSTRATION_MAX);
        if (map != null) illustration(ctx, map, "Plan — " + r.getName());
    }

    /**
     * Sorties narratives d'une scene en HTML : nom de la scene cible cliquable et sa page
     * (« Vers « La crypte » (p. 12) — Si les PJ fouillent [indice] »).
     */
    private static List<String> sceneBranchItems(List<SceneBranch> branches, Structure st) {
        List<String> items = new ArrayList<>();
        if (branches == null) return items;
        for (SceneBranch br : branches) {
            String anchor = "scene-" + br.targetSceneId();
            StringBuilder line = new StringBuilder("Vers « ")
                    .append(xref(anchor, st.sceneNames.getOrDefault(br.targetSceneId(), "?")))
                    .append(" » ").append(pageRef(anchor));
            if (notBlank(br.label())) line.append(" — ").append(esc(br.label().trim()));
            String kind = switch (br.kind()) {
                case CLUE -> "indice";
                case LEAD -> "piste";
                case EXIT -> null;
            };
            if (kind != null) line.append(" [").append(kind).append("]");
            if (notBlank(br.condition())) line.append(" (condition : ").append(esc(br.condition().trim())).append(")");
            items.add(line.toString());
        }
        return items;
    }

    /** "Vers <cible> — <libelle> [indice] (condition : ...)" avec les morceaux presents. */
    private static String branchLine(String target, String label, String kind, String condition) {
        StringBuilder line = new StringBuilder("Vers « ").append(target).append(" »");
        if (notBlank(label)) line.append(" — ").append(label.trim());
        if (kind != null) line.append(" [").append(kind).append("]");
        if (notBlank(condition)) line.append(" (condition : ").append(condition.trim()).append(")");
        return line.toString();
    }

    /**
     * Encadre de combat (reserve au MJ) : difficulte, adversaires du bestiaire en renvoi vers
     * leur fiche (« Bandit (p. 24) »), puis texte libre. Rien si tout est vide.
     */
    private static void combatBox(Ctx ctx, String label, String difficulty, List<String> enemyIds,
                                  String freeText, String tactics, Structure st) {
        if (!ctx.gm) return;
        List<String> enemies = new ArrayList<>();
        if (enemyIds != null) {
            for (String id : enemyIds) {
                String name = st.enemyNames.get(id);
                if (name != null) enemies.add(xref("enemy-" + id, name) + " " + pageRef("enemy-" + id));
            }
        }
        if (!notBlank(difficulty) && enemies.isEmpty() && !notBlank(freeText) && !notBlank(tactics)) return;
        StringBuilder b = ctx.body;
        String boxText = Objects.toString(difficulty, "") + "\n" + String.join("\n", enemies)
                + "\n" + Objects.toString(freeText, "") + "\n" + Objects.toString(tactics, "");
        b.append("<div class=\"box combat").append(isLongBox(boxText) ? " flow" : "")
                .append("\"><div class=\"box-label\">").append(esc(label)).append(DIV_CLOSE);
        prose(b, difficulty);
        if (!enemies.isEmpty()) {
            b.append("<ul class=\"prose-list\">");
            for (String e : enemies) b.append("<li>").append(e).append("</li>");
            b.append("</ul>");
        }
        prose(b, freeText);
        block(b, "Tactique et moral", tactics);
        b.append(DIV_CLOSE);
    }

    // ----- Quetes libres / transversales (celles SANS conteneur dans la narration) -----

    private void quests(Ctx ctx, Structure st) {
        List<QuestJpaEntity> quests = st.standaloneQuests;
        if (quests.isEmpty()) return;

        StringBuilder b = ctx.body;
        b.append("<h1 class=\"part\" id=\"part-quests\">Quêtes</h1>");
        ctx.addToc(0, "Quêtes", "part-quests");
        StringBuilder qBms = new StringBuilder();
        for (QuestJpaEntity q : quests) qBms.append(bookmark(q.getName(), "quest-" + q.getId(), ""));
        ctx.bookmarks.append(bookmark("Quêtes", "part-quests", qBms.toString()));

        ctx.beginColumns();
        ctx.markPageTop();
        for (QuestJpaEntity q : quests) {
            ctx.addToc(1, q.getName(), "quest-" + q.getId());
            standaloneQuest(ctx, q, st);
            // Image « fondue en bas de page » : son emplacement suit la quete, hors colonnes.
            String fade = fadeBottomId(ctx, gallery(q));
            if (fade != null && !ctx.unfaded.contains(fade)) fadeBottom(ctx, fade);
        }
        ctx.endColumns();
    }

    /** Une quete libre/transversale : ses champs + les scenes de ses conteneurs (arc SYSTEM masque). */
    private void standaloneQuest(Ctx ctx, QuestJpaEntity q, Structure st) {
        StringBuilder b = ctx.body;
        // Parchemin : une quete illustree s'ouvre, comme un chapitre, sur un bandeau pleine largeur
        // (ou sur la planche ou le bandeau fondu que l'auteur a choisi).
        Gallery gallery = gallery(q);
        String opener = ctx.parchment ? openerId(ctx, gallery) : null;
        PdfImage openerImage = image(ctx, opener);
        if (openerImage != null) {
            boolean plate = open(ctx, opener, openerImage, gallery.placement(opener), false);
            ctx.beginColumns();
            if (plate) ctx.markPageTop();
        } else {
            opener = null;
        }
        b.append("<div class=\"chapter\"><div class=\"chapter-head\" id=\"quest-").append(q.getId())
                .append("\"><span class=\"eyebrow\">Quête</span>").append(esc(q.getName())).append(DIV_CLOSE);
        illustrations(ctx, without(plain(ctx, gallery), opener));
        ctx.opening(q.getDescription());
        ctx.gmBlock(LABEL_CONDITIONS, renderPrerequisites(q.getPrerequisites(), st.questNames));
        if (ctx.gm) blockHtml(ctx.body, LABEL_NOEUDS, questNodeItems(q, st));
        block(b, LABEL_OBJECTIFS_JOUEURS, q.getPlayerObjectives());
        ctx.gmBlock(LABEL_ENJEUX_NARRATIFS, q.getNarrativeStakes());
        ctx.gmBox(CSS_SECRET, LABEL_NOTES_MJ, q.getGmNotes());
        // Scenes de ses conteneurs (arc SYSTEM, masque de la narration) : c'est ICI
        // que vit le contenu jouable d'une quete libre.
        questContainerScenes(ctx, q, st);
        // Image destinee au bas de la derniere page : repere de fin de texte, ou image ordinaire
        // quand la premiere passe a montre que la place manque.
        String fade = fadeBottomId(ctx, gallery);
        if (fade != null && ctx.unfaded.contains(fade)) figure(ctx, image(ctx, fade), imageEncoder.caption(fade));
        else if (fade != null) fadeMark(ctx);
        b.append(DIV_CLOSE);
    }

    private void questContainerScenes(Ctx ctx, QuestJpaEntity q, Structure st) {
        if (q.getNodes() == null) return;
        Set<String> containers = st.containerChapterIds(q);
        for (QuestNodeRef n : q.getNodes()) {
            for (SceneJpaEntity sc : containerScenes(n, containers, st)) {
                scene(ctx, sc, st, SCENE_IN_QUEST);
                ctx.scenes++;
            }
        }
    }

    /** Scenes du chapitre reference par ce noeud, si c'est bien un conteneur de la quete. */
    private static List<SceneJpaEntity> containerScenes(QuestNodeRef n, Set<String> containers, Structure st) {
        if (n.nodeType() != NodeType.CHAPTER || !containers.contains(n.nodeId())) return List.of();
        List<SceneJpaEntity> scenes = st.scenesByChapter.get(Long.parseLong(n.nodeId()));
        return scenes != null ? scenes : List.of();
    }

    /** Prérequis d'une quête en texte lisible (une ligne par condition). */
    private String renderPrerequisites(List<Prerequisite> prereqs, Map<String, String> questNames) {
        if (prereqs == null || prereqs.isEmpty()) return null;
        List<String> parts = new ArrayList<>();
        for (Prerequisite p : prereqs) {
            if (p instanceof Prerequisite.QuestCompleted qc) {
                parts.add("Quête « " + questNames.getOrDefault(qc.questId(), "?") + " » terminée");
            } else if (p instanceof Prerequisite.SessionReached sr) {
                parts.add("Séance " + sr.minSessionNumber() + " atteinte");
            } else if (p instanceof Prerequisite.FlagSet fs) {
                parts.add("Fait : " + fs.flagName());
            }
        }
        return joinAsList(parts);
    }

    /**
     * Nœuds narratifs (chapitres / scènes) traversés par la quête, en texte lisible.
     * Les chapitres-CONTENEURS de la quete sont exclus : c'est de la plomberie (le jumeau
     * porte le meme nom que la quete), pas un lien narratif.
     */
    private static List<String> questNodeItems(QuestJpaEntity q, Structure st) {
        List<String> items = new ArrayList<>();
        if (q.getNodes() == null) return items;
        Set<String> containers = st.containerChapterIds(q);
        for (QuestNodeRef n : q.getNodes()) {
            if (n.nodeType() == NodeType.SCENE) {
                String anchor = "scene-" + n.nodeId();
                items.add("Scène : " + xref(anchor, st.sceneNames.getOrDefault(n.nodeId(), "?")) + " " + pageRef(anchor));
            } else if (!containers.contains(n.nodeId())) {
                String anchor = "ch-" + n.nodeId();
                items.add("Chapitre : " + xref(anchor, st.chapterNames.getOrDefault(n.nodeId(), "?")) + " " + pageRef(anchor));
            }
        }
        return items;
    }

    /** Plusieurs elements -> lignes "- ..." (rendues en vraies puces par parseBlocks). */
    private static String joinAsList(List<String> parts) {
        if (parts.isEmpty()) return null;
        if (parts.size() == 1) return parts.get(0);
        StringBuilder s = new StringBuilder();
        for (String p : parts) {
            if (!s.isEmpty()) s.append('\n');
            s.append("- ").append(p);
        }
        return s.toString();
    }

    // ----- PNJ / Ennemis (groupes par dossier) -----

    /** Une fiche persona generique pour la mise en page (PNJ ou ennemi). */
    record PersonaRow(Long id, int order, String name, String folder, String level, String portraitId,
                              Map<String, String> values, Map<String, Map<String, String>> keyValueValues,
                              Map<String, List<String>> imageValues, Map<String, String> foundryStats,
                              NpcStory story) {}

    private List<PersonaRow> npcEntries(CampaignJpaEntity c) {
        List<PersonaRow> out = new ArrayList<>();
        for (NpcJpaEntity n : npcRepo.findByCampaignIdOrderByOrderAsc(c.getId())) {
            out.add(new PersonaRow(n.getId(), n.getOrder(), n.getName(), n.getFolder(), null, n.getPortraitImageId(),
                    n.getValues(), n.getKeyValueValues(), n.getImageValues(), null, n.getStory()));
        }
        return out;
    }

    private List<PersonaRow> enemyEntries(CampaignJpaEntity c) {
        List<PersonaRow> out = new ArrayList<>();
        for (EnemyJpaEntity e : enemyRepo.findByCampaignIdOrderByOrderAsc(c.getId())) {
            out.add(new PersonaRow(e.getId(), e.getOrder(), e.getName(), e.getFolder(), e.getLevel(), e.getPortraitImageId(),
                    e.getValues(), e.getKeyValueValues(), e.getImageValues(), e.getFoundryStats(), null));
        }
        return out;
    }

    private void personas(Ctx ctx, String partId, String title,
                          List<PersonaRow> rows, List<TemplateField> template, boolean enemy) {
        if (rows.isEmpty()) return;
        if (enemy) ctx.enemies = rows.size();
        else ctx.npcs = rows.size();

        StringBuilder b = ctx.body;
        b.append("<h1 class=\"part\" id=\"").append(partId).append("\">").append(esc(title)).append("</h1>");
        ctx.addToc(0, title, partId);

        FolderGroups groups = groupByFolder(rows);
        StringBuilder fBms = new StringBuilder();
        int fi = 0;
        for (Map.Entry<String, List<PersonaRow>> e : groups.byFolder().entrySet()) {
            String anchor = partId + "-f" + (fi++);
            personaFolderSection(ctx, template, enemy, anchor, e.getKey(), e.getValue(), fBms);
        }
        if (!groups.ungrouped().isEmpty()) {
            String ungroupedAnchor = groups.byFolder().isEmpty() ? null : partId + "-f" + fi;
            personaUngroupedSection(ctx, template, enemy, ungroupedAnchor, groups.ungrouped(), fBms);
        }
        ctx.bookmarks.append(bookmark(title, partId, fBms.toString()));
    }

    /** Regroupement par dossier (dossiers tries, non-classes a part). */
    private record FolderGroups(Map<String, List<PersonaRow>> byFolder, List<PersonaRow> ungrouped) {}

    private static FolderGroups groupByFolder(List<PersonaRow> rows) {
        Map<String, List<PersonaRow>> byFolder = new TreeMap<>();
        List<PersonaRow> ungrouped = new ArrayList<>();
        for (PersonaRow r : rows) {
            String f = r.folder() != null ? r.folder().trim() : "";
            if (f.isEmpty()) ungrouped.add(r);
            else byFolder.computeIfAbsent(f, k -> new ArrayList<>()).add(r);
        }
        return new FolderGroups(byFolder, ungrouped);
    }

    private void personaFolderSection(Ctx ctx, List<TemplateField> template, boolean enemy, String anchor,
                                      String folderKey, List<PersonaRow> rows, StringBuilder fBms) {
        StringBuilder b = ctx.body;
        String label = folderKey.replace("/", " / ");
        ctx.addToc(1, label, anchor);
        fBms.append(bookmark(label, anchor, ""));
        b.append(H3_FOLDER_OPEN).append(anchor).append("\">").append(esc(label)).append("</h3>");
        rows.sort(java.util.Comparator.comparingInt(PersonaRow::order));
        for (PersonaRow r : rows) personaCard(ctx, r, template, enemy);
    }

    private void personaUngroupedSection(Ctx ctx, List<TemplateField> template, boolean enemy, String anchor,
                                         List<PersonaRow> ungrouped, StringBuilder fBms) {
        StringBuilder b = ctx.body;
        if (anchor != null) {
            ctx.addToc(1, LABEL_SANS_DOSSIER, anchor);
            fBms.append(bookmark(LABEL_SANS_DOSSIER, anchor, ""));
            b.append(H3_FOLDER_OPEN).append(anchor).append("\">Sans dossier</h3>");
        }
        ungrouped.sort(java.util.Comparator.comparingInt(PersonaRow::order));
        for (PersonaRow r : ungrouped) personaCard(ctx, r, template, enemy);
    }

    private void personaCard(Ctx ctx, PersonaRow r, List<TemplateField> template, boolean enemy) {
        StringBuilder b = ctx.body;
        // Mise en page en TABLE (portrait | contenu) : openhtmltopdf gere mal le float
        // + overflow (le texte se superposait au portrait).
        b.append("<div class=\"card").append(ctx.parchment && enemy ? " statblock" : "")
                .append("\" id=\"").append(enemy ? "enemy-" : "npc-").append(r.id())
                .append("\"><table class=\"persona\"><tr>");
        PdfImage portrait = ctx.parchment
                ? imageEncoder.image(r.portraitId(), ctx.imageSpec(PdfImageEncoder.PORTRAIT_MAX))
                : imageEncoder.image(r.portraitId(), PdfImageEncoder.PORTRAIT_MAX);
        if (portrait != null && ctx.parchment) {
            // Portrait dans un cadre dessine (filets et coins), jamais une image de cadre.
            b.append("<td class=\"persona-portrait\">").append(PdfFigures.figure(portrait,
                    PdfFigures.fit(portrait, PORTRAIT_FRAMED_WIDTH_CM, PORTRAIT_MAX_HEIGHT_CM + 0.4), null, "center"))
                    .append("</td>");
        } else if (portrait != null) {
            double widthCm = Math.min(3.0, PORTRAIT_MAX_HEIGHT_CM * portrait.w() / portrait.h());
            b.append("<td class=\"persona-portrait\"><img style=\"width:").append(cm(widthCm))
                    .append("\" src=\"").append(portrait.uri()).append("\"/></td>");
        }
        b.append("<td class=\"persona-content\">");
        b.append("<div class=\"persona-name\">").append(esc(r.name()));
        if (notBlank(r.level())) b.append(" <span class=\"level\">Niv. ").append(esc(r.level())).append(SPAN_CLOSE);
        String role = r.story() != null ? ROLE_LABELS.get(r.story().role()) : null;
        if (ctx.gm && role != null) b.append(" <span class=\"level\">").append(role).append(SPAN_CLOSE);
        b.append(DIV_CLOSE);
        if (r.story() != null) {
            block(b, "Signe distinctif", r.story().mannerism());
            ctx.gmBlock("Motivation", r.story().motivation());
            ctx.gmBlock("Ce qu'il sait", r.story().knowledge());
        }

        // Largeur utile de la fiche : marges de la carte, colonne du portrait.
        ctx.cardWidthCm = ctx.contentWidthCm() - 0.8 - (portrait != null ? PORTRAIT_FRAMED_WIDTH_CM + 0.5 : 0);
        renderFields(ctx, template, r.values(), r.keyValueValues(), r.imageValues(), null);
        ctx.cardWidthCm = 0;

        if (enemy && r.foundryStats() != null) {
            Map<String, String> clean = cleanStats(r.foundryStats());
            if (!clean.isEmpty()) {
                b.append("<div class=\"field-label\">Statistiques</div><table class=\"stats-table\"><tbody>");
                int row = 0;
                for (Map.Entry<String, String> s : clean.entrySet()) {
                    b.append(trTag(row++))
                            .append("<th>").append(esc(s.getKey())).append("</th><td>")
                            .append(esc(s.getValue())).append(TD_TR_CLOSE);
                }
                b.append(TBODY_TABLE_CLOSE);
            }
        }
        b.append("</td></tr></table></div>");
    }

    /** Libelles des roles d'un PNJ dans l'histoire (fiche « role dans l'histoire »). */
    private static final Map<String, String> ROLE_LABELS = Map.of(
            "OPPONENT", "Opposant", "ALLY", "Allié", "RESOURCE", "Ressource", "EXTRA", "Figurant");

    /** Valeurs de stats considerees comme "vides"/bruit (masquees dans le livret). */
    private static final Set<String> STAT_NOISE_VALUES = Set.of("0", "0.0", "false", "none", "null", "", "-", "—");
    /** Premier segment de chemin a elaguer du libelle (purement structurel). */
    private static final Set<String> STAT_DROP_PREFIX = Set.of("attributes", "details", "system", "data");
    /** Segments sans information pour un lecteur ("hp value" -> "PV"). */
    private static final Set<String> STAT_DROP_SEGMENTS = Set.of("attributes", "abilities", "details",
            "system", "data", "value", "traits", "skills");
    /**
     * Abreviations et termes courants des systemes Foundry (dnd5e, pf2e...) traduits pour
     * un livret francais ; un segment inconnu garde son libelle humanise.
     */
    private static final Map<String, String> STAT_TERMS = Map.ofEntries(
            Map.entry("hp", "PV"), Map.entry("ac", "CA"), Map.entry("cr", "FP"),
            Map.entry("str", "FOR"), Map.entry("dex", "DEX"), Map.entry("con", "CON"),
            Map.entry("int", "INT"), Map.entry("wis", "SAG"), Map.entry("cha", "CHA"),
            Map.entry("max", "max"), Map.entry("temp", "temp."), Map.entry("level", "niveau"),
            Map.entry("xp", "XP"), Map.entry("init", "initiative"), Map.entry("prof", "maîtrise"),
            Map.entry("movement", "déplacement"), Map.entry("speed", "vitesse"),
            Map.entry("walk", "marche"), Map.entry("fly", "vol"), Map.entry("swim", "nage"),
            Map.entry("climb", "escalade"), Map.entry("burrow", "fouissement"),
            Map.entry("senses", "sens"), Map.entry("darkvision", "vision dans le noir"),
            Map.entry("languages", "langues"), Map.entry("alignment", "alignement"),
            Map.entry("type", "type"), Map.entry("size", "taille"), Map.entry("perception", "perception"),
            Map.entry("spelldc", "DD des sorts"), Map.entry("dc", "DD"), Map.entry("creaturetype", "type de créature"));

    /**
     * Nettoie le snapshot de stats Foundry pour le livret : retire le bruit (valeurs
     * 0/false/none/vides, options techniques type rollMode) et humanise les clés
     * ("attributes.hp.value" -> "Hp value"). Conserve l'ordre alphabetique des clés.
     */
    private static Map<String, String> cleanStats(Map<String, String> stats) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : new TreeMap<>(stats).entrySet()) {
            String v = cleanStatValue(e.getKey(), e.getValue());
            if (v != null) out.put(humanizeStatKey(e.getKey()), v);
        }
        return out;
    }

    /** Valeur nettoyee d'une stat, ou null si bruit (0/false/none/vide, ou option rollMode technique). */
    private static String cleanStatValue(String key, String val) {
        if (key == null || val == null) return null;
        String v = val.trim();
        if (STAT_NOISE_VALUES.contains(v.toLowerCase())) return null;
        String lk = key.toLowerCase();
        if (lk.contains("rollmode") || lk.endsWith(".defaultrollmode")) return null;
        return v;
    }

    /**
     * "attributes.hp.value" -> "PV" ; "abilities.str.value" -> "FOR" ; "attributes.hp.max" ->
     * "PV max" ; "details.cr" -> "FP" ; segment inconnu : camelCase humanise ("Creature type").
     */
    static String humanizeStatKey(String key) {
        String[] parts = key.split("\\.");
        int start = (parts.length > 1 && STAT_DROP_PREFIX.contains(parts[0].toLowerCase())) ? 1 : 0;
        List<String> words = new ArrayList<>();
        for (String part : Arrays.asList(parts).subList(start, parts.length)) {
            String lower = part.toLowerCase(Locale.ROOT);
            if (STAT_DROP_SEGMENTS.contains(lower) && parts.length - start > 1) continue;
            String term = STAT_TERMS.get(lower);
            words.add(term != null ? term
                    : part.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT).trim()); // camelCase -> mots
        }
        String s = String.join(" ", words).trim();
        if (s.isEmpty()) return key;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ----- Tables aleatoires (le contenu le plus « papier » du livret) -----

    private void randomTables(Ctx ctx, CampaignJpaEntity campaign) {
        List<RandomTableJpaEntity> tables = randomTableRepo.findByCampaignIdOrderByOrderAsc(campaign.getId());
        if (tables.isEmpty()) return;
        ctx.randomTables = tables.size();

        StringBuilder b = ctx.body;
        b.append("<h1 class=\"part\" id=\"part-tables\">Tables aléatoires</h1>");
        ctx.addToc(0, "Tables aléatoires", "part-tables");
        StringBuilder tBms = new StringBuilder();
        for (RandomTableJpaEntity t : tables) tBms.append(bookmark(t.getName(), "rt-" + t.getId(), ""));
        ctx.bookmarks.append(bookmark("Tables aléatoires", "part-tables", tBms.toString()));

        for (RandomTableJpaEntity t : tables) {
            ctx.addToc(1, t.getName(), "rt-" + t.getId());
            randomTableCard(b, t);
        }
    }

    private void randomTableCard(StringBuilder b, RandomTableJpaEntity t) {
        b.append("<div class=\"card\" id=\"rt-").append(t.getId()).append("\"><div class=\"card-body\">");
        b.append("<div class=\"persona-name\">").append(esc(t.getName()));
        if (notBlank(t.getDiceFormula())) {
            b.append(" <span class=\"level\">").append(esc(t.getDiceFormula())).append(SPAN_CLOSE);
        }
        b.append(DIV_CLOSE);
        block(b, LABEL_DESCRIPTION, t.getDescription());
        if (!t.getEntries().isEmpty()) {
            randomTableEntries(b, t);
        }
        b.append("</div></div>");
    }

    private void randomTableEntries(StringBuilder b, RandomTableJpaEntity t) {
        b.append("<table class=\"stats-table\"><thead><tr><th class=\"roll-col\">")
                .append(esc(notBlank(t.getDiceFormula()) ? t.getDiceFormula() : "Jet"))
                .append("</th><th>Résultat</th></tr></thead><tbody>");
        int row = 0;
        for (RandomTableEntryJpaEntity e : t.getEntries()) {
            String roll = e.getMinRoll() == e.getMaxRoll()
                    ? String.valueOf(e.getMinRoll())
                    : e.getMinRoll() + "–" + e.getMaxRoll();
            b.append(trTag(row++))
                    .append("<td class=\"roll-col\">").append(esc(roll)).append("</td><td>")
                    .append(esc(e.getLabel()));
            if (notBlank(e.getDetail())) {
                b.append("<br/><span class=\"entry-detail\">").append(multiline(e.getDetail())).append(SPAN_CLOSE);
            }
            b.append(TD_TR_CLOSE);
        }
        b.append(TBODY_TABLE_CLOSE);
    }

    // ----- Lore (pages groupees par dossier) -----

    private void lore(Ctx ctx, CampaignJpaEntity campaign, Structure st) {
        String loreId = campaign.getLoreId();
        if (loreId == null || loreId.isBlank()) return;
        Long lid;
        try { lid = Long.parseLong(loreId); } catch (NumberFormatException ex) { return; }

        List<PageJpaEntity> pages = new ArrayList<>(pageRepo.findByLoreId(lid));
        if (ctx.opt.loreScope() == LoreScope.LINKED) {
            Set<String> linked = linkedPageIds(campaign, st);
            pages.removeIf(p -> !linked.contains(String.valueOf(p.getId())));
        }
        if (pages.isEmpty()) return;
        ctx.lorePages = pages.size();

        StringBuilder b = ctx.body;
        b.append("<h1 class=\"part\" id=\"part-lore\">Lore</h1>");
        ctx.addToc(0, "Lore", "part-lore");

        // Chemins de dossiers (LoreNode) + templates par id.
        Map<Long, LoreNodeJpaEntity> nodes = new HashMap<>();
        for (LoreNodeJpaEntity n : loreNodeRepo.findByLoreId(lid)) nodes.put(n.getId(), n);
        Map<Long, TemplateJpaEntity> templates = new HashMap<>();
        for (TemplateJpaEntity t : templateRepo.findByLoreId(lid)) templates.put(t.getId(), t);

        Map<String, List<PageJpaEntity>> byPath = new TreeMap<>();
        for (PageJpaEntity p : pages) {
            byPath.computeIfAbsent(nodePath(p.getNodeId(), nodes), k -> new ArrayList<>()).add(p);
        }
        StringBuilder fBms = new StringBuilder();
        int fi = 0;
        for (Map.Entry<String, List<PageJpaEntity>> e : byPath.entrySet()) {
            String label = e.getKey().isEmpty() ? LABEL_SANS_DOSSIER : e.getKey();
            String anchor = "lore-f" + (fi++);
            ctx.addToc(1, label, anchor);
            fBms.append(bookmark(label, anchor, ""));
            b.append(H3_FOLDER_OPEN).append(anchor).append("\">").append(esc(label)).append("</h3>");
            e.getValue().sort(java.util.Comparator.comparingInt(PageJpaEntity::getOrder));
            for (PageJpaEntity p : e.getValue()) {
                b.append("<div class=\"card flow\"><div class=\"card-body\"><div class=\"persona-name\">")
                        .append(esc(p.getTitle())).append(DIV_CLOSE);
                List<TemplateField> tpl = p.getTemplateId() != null
                        ? fieldsOf(templates.get(p.getTemplateId())) : null;
                ctx.cardWidthCm = ctx.contentWidthCm() - 0.8;
                renderFields(ctx, tpl, p.getValues(), p.getKeyValueValues(), p.getImageValues(), p.getTableValues());
                ctx.cardWidthCm = 0;
                b.append("</div></div>");
            }
        }
        ctx.bookmarks.append(bookmark("Lore", "part-lore", fBms.toString()));
    }

    /**
     * Pages de lore citees par le contenu de la campagne (pages liees des arcs, chapitres,
     * scenes, quetes et PNJ) : l'export « pages liees » evite de livrer tout l'univers,
     * secrets des autres campagnes compris.
     */
    private Set<String> linkedPageIds(CampaignJpaEntity campaign, Structure st) {
        Set<String> ids = new HashSet<>();
        for (ArcJpaEntity a : st.arcs) addAllNonNull(ids, a.getRelatedPageIds());
        for (List<ChapterJpaEntity> chs : st.chaptersByArc.values()) {
            for (ChapterJpaEntity ch : chs) addAllNonNull(ids, ch.getRelatedPageIds());
        }
        for (List<SceneJpaEntity> scs : st.scenesByChapter.values()) {
            for (SceneJpaEntity sc : scs) addAllNonNull(ids, sc.getRelatedPageIds());
        }
        for (QuestJpaEntity q : st.quests) addAllNonNull(ids, q.getRelatedPageIds());
        for (NpcJpaEntity n : npcRepo.findByCampaignIdOrderByOrderAsc(campaign.getId())) {
            addAllNonNull(ids, n.getRelatedPageIds());
        }
        return ids;
    }

    private static void addAllNonNull(Set<String> into, List<String> values) {
        if (values != null) into.addAll(values);
    }

    private String nodePath(Long nodeId, Map<Long, LoreNodeJpaEntity> nodes) {
        if (nodeId == null) return "";
        Deque<String> parts = new ArrayDeque<>();
        Long cur = nodeId;
        int guard = 0;
        while (cur != null && guard++ < 30) {
            LoreNodeJpaEntity n = nodes.get(cur);
            if (n == null) break;
            if (n.getName() != null) parts.addFirst(n.getName());
            cur = n.getParentId();
        }
        return String.join(" / ", parts);
    }

    // ----- Rendu des champs pilotes par template -----

    private void renderFields(Ctx ctx, List<TemplateField> template, Map<String, String> values,
                              Map<String, Map<String, String>> keyValueValues,
                              Map<String, List<String>> imageValues,
                              Map<String, List<Map<String, String>>> tableValues) {
        StringBuilder b = ctx.body;
        // Repli : pas de template -> paires brutes cle=valeur.
        if (template == null || template.isEmpty()) {
            if (values != null) {
                for (Map.Entry<String, String> e : values.entrySet()) block(b, e.getKey(), e.getValue());
            }
            return;
        }
        for (int i = 0; i < template.size(); i++) {
            TemplateField f = template.get(i);
            if (f == null || f.getName() == null || f.getType() == null) continue;
            if (ctx.parchment && f.getType() == FieldType.IMAGE) {
                // Une image seule est habillee par le champ de texte qui la suit, s'il est assez long.
                TemplateField next = i + 1 < template.size() ? template.get(i + 1) : null;
                boolean text = next != null && next.getName() != null && next.getType() == FieldType.TEXT;
                String nextValue = text && values != null ? values.get(next.getName()) : null;
                List<String> ids = imageValues != null ? imageValues.get(f.getName()) : null;
                if (fieldFigures(ctx, f.getName(), ids, text ? next.getName() : null, nextValue)) i++;
                continue;
            }
            renderField(ctx, f, values, keyValueValues, imageValues, tableValues);
        }
    }

    /**
     * Champ IMAGE d'une fiche ou d'une page de lore (theme Parchemin). Le nom du champ sert de
     * legende (« Blason », « Carte de la region »), faute de legende propre a l'image. Une image
     * seule est habillee par le texte du champ suivant quand il suffit a la couvrir ; plusieurs
     * images forment une rangee.
     *
     * @return vrai si le champ de texte suivant a ete rendu ici, avec l'image
     */
    private boolean fieldFigures(Ctx ctx, String name, List<String> ids, String nextLabel, String nextText) {
        List<PdfImage> images = new ArrayList<>();
        String lastId = null;
        if (ids != null) {
            for (String id : ids) {
                PdfImage img = image(ctx, id);
                if (img == null) continue;
                images.add(img);
                lastId = id;
            }
        }
        if (images.isEmpty()) return false;
        StringBuilder b = ctx.body;
        PdfExportOptions.PageFormat f = ctx.opt.format();
        double width = ctx.cardWidthCm > 0 ? ctx.cardWidthCm : ctx.contentWidthCm();
        double maxHeight = ILLUSTRATION_MAX_HEIGHT_CM * f.widthCm / PdfExportOptions.PageFormat.A4.widthCm;
        if (images.size() > 1) {
            b.append(PdfFigures.gallery(images, width, maxHeight * 0.45, name));
            return false;
        }
        PdfImage img = images.get(0);
        String own = imageEncoder.caption(lastId);
        String caption = notBlank(own) ? own : name;
        PdfFigures.Measure measure = new PdfFigures.Measure(width, ctx.textHeightCm(), ctx.bodyPt(), false);
        PdfFigures.Lead lead = PdfFigures.lead(b, img, caption, measure,
                nextText == null ? List.of() : List.of(nextText));
        if (lead.used()) {
            lead.open();
            lead.figure();
            block(b, nextLabel, nextText);
            lead.close();
            return true;
        }
        b.append("<div class=\"illus\">")
                .append(PdfFigures.figure(img, PdfFigures.fit(img, width * 0.7, maxHeight * 0.7), caption, "center"))
                .append(DIV_CLOSE);
        return false;
    }

    private void renderField(Ctx ctx, TemplateField f, Map<String, String> values,
                              Map<String, Map<String, String>> keyValueValues,
                              Map<String, List<String>> imageValues,
                              Map<String, List<Map<String, String>>> tableValues) {
        StringBuilder b = ctx.body;
        switch (f.getType()) {
            case TEXT, NUMBER -> block(b, f.getName(), values != null ? values.get(f.getName()) : null);
            case KEY_VALUE_LIST -> renderKeyValueField(b, f, keyValueValues);
            case IMAGE -> illustrations(ctx, imageValues != null ? imageValues.get(f.getName()) : null);
            case TABLE -> renderTableField(b, f, tableValues);
        }
    }

    private void renderKeyValueField(StringBuilder b, TemplateField f, Map<String, Map<String, String>> keyValueValues) {
        Map<String, String> inner = keyValueValues != null ? keyValueValues.get(f.getName()) : null;
        List<String> labels = f.getLabels();
        if (inner != null && labels != null && labels.stream().anyMatch(l -> notBlank(inner.get(l)))) {
            keyValueTable(b, f.getName(), labels, inner);
        }
    }

    private void renderTableField(StringBuilder b, TemplateField f, Map<String, List<Map<String, String>>> tableValues) {
        List<Map<String, String>> data = tableValues != null ? tableValues.get(f.getName()) : null;
        List<String> cols = f.getLabels();
        if (data == null || data.isEmpty() || cols == null || cols.isEmpty()) return;
        b.append("<div class=\"field-label\">").append(esc(f.getName()))
                .append("</div><table class=\"stats-table\"><thead><tr>");
        for (String col : cols) b.append("<th>").append(esc(col)).append("</th>");
        b.append("</tr></thead><tbody>");
        int row = 0;
        for (Map<String, String> line : data) {
            b.append(trTag(row++));
            for (String col : cols) b.append("<td>").append(esc(line.get(col))).append("</td>");
            b.append("</tr>");
        }
        b.append(TBODY_TABLE_CLOSE);
    }

    /**
     * Liste cle/valeur : en TABLEAU HORIZONTAL compact quand cela ressemble a une ligne de
     * caracteristiques (peu d'entrees, libelles et valeurs courts — FOR/DEX/CON...),
     * sinon en tableau vertical classique a deux colonnes.
     */
    private void keyValueTable(StringBuilder b, String name, List<String> labels, Map<String, String> inner) {
        b.append("<div class=\"field-label\">").append(esc(name)).append(DIV_CLOSE);
        if (isCompactKeyValue(labels, inner)) {
            keyValueTableCompact(b, labels, inner);
        } else {
            keyValueTableVertical(b, labels, inner);
        }
    }

    private static boolean isCompactKeyValue(List<String> labels, Map<String, String> inner) {
        return labels.size() >= 2 && labels.size() <= 8
                && labels.stream().allMatch(l -> l != null && l.length() <= 5)
                && labels.stream().allMatch(l -> {
                    String v = inner.get(l);
                    return v == null || v.trim().length() <= 8;
                });
    }

    private void keyValueTableCompact(StringBuilder b, List<String> labels, Map<String, String> inner) {
        b.append("<table class=\"stat-array\"><tr>");
        for (String label : labels) b.append("<th>").append(esc(label)).append("</th>");
        b.append("</tr><tr>");
        for (String label : labels) {
            String v = inner.get(label);
            b.append("<td>").append(notBlank(v) ? esc(v) : "—").append("</td>");
        }
        b.append("</tr></table>");
    }

    private void keyValueTableVertical(StringBuilder b, List<String> labels, Map<String, String> inner) {
        b.append("<table class=\"stats-table\"><tbody>");
        int row = 0;
        for (String label : labels) {
            String v = inner.get(label);
            if (!notBlank(v)) continue;
            b.append(trTag(row++))
                    .append("<th>").append(esc(label)).append("</th><td>")
                    .append(esc(v)).append(TD_TR_CLOSE);
        }
        b.append(TBODY_TABLE_CLOSE);
    }

    // ----- Illustrations -----

    /** Galerie d'illustrations (liste d'ids d'images) -> blocs image centres, hauteur bornee. */
    private void illustrations(Ctx ctx, List<String> imageIds) {
        if (imageIds == null) return;
        for (String id : imageIds) {
            if (ctx.parchment) {
                figure(ctx, image(ctx, id), imageEncoder.caption(id));
                continue;
            }
            PdfImage img = imageEncoder.image(id, PdfImageEncoder.ILLUSTRATION_MAX);
            if (img != null) illustration(ctx, img, null);
        }
    }

    /** Theme Parchemin : image encadree, centree sur la colonne, hauteur bornee, legende sobre. */
    private static void figure(Ctx ctx, PdfImage img, String caption) {
        if (img == null) return;
        double maxHeight = ILLUSTRATION_MAX_HEIGHT_CM * ctx.opt.format().widthCm / PdfExportOptions.PageFormat.A4.widthCm;
        // En colonnes, l'image est insecable : elle doit tenir sous un bandeau (legende comprise).
        if (ctx.columns) maxHeight = Math.min(maxHeight, ctx.textHeightCm() * UNBREAKABLE_MAX_HEIGHT_RATIO - 0.5);
        // Reserve le retrait des pieces imbriquees.
        double width = PdfFigures.fit(img, ctx.contentWidthCm() - 0.4, maxHeight);
        ctx.body.append("<div class=\"illus\">").append(PdfFigures.figure(img, width, caption, "center")).append(DIV_CLOSE);
    }

    /**
     * Une illustration centree, avec legende optionnelle. La largeur est calculee pour que
     * la hauteur affichee reste bornee : une image tres verticale ne mange plus la page.
     */
    private void illustration(Ctx ctx, PdfImage img, String caption) {
        if (ctx.parchment) {
            figure(ctx, img, caption);
            return;
        }
        StringBuilder b = ctx.body;
        // Hauteur bornee proportionnellement au format (A5 : environ 7,8 cm).
        double maxHeight = ILLUSTRATION_MAX_HEIGHT_CM * ctx.opt.format().widthCm / PdfExportOptions.PageFormat.A4.widthCm;
        // Reserve les retraits des encadres et pieces imbriques, y compris en deux colonnes.
        double maxWidth = ctx.contentWidthCm() - (ctx.columns ? 1.2 : 0);
        double widthCm = Math.min(maxWidth, maxHeight * img.w() / img.h());
        b.append("<div class=\"illus\"><img style=\"width:").append(cm(widthCm))
                .append("\" src=\"").append(img.uri()).append("\"/>");
        if (caption != null) {
            b.append("<div class=\"caption\">").append(esc(caption)).append(DIV_CLOSE);
        }
        b.append(DIV_CLOSE);
    }

    // ====================================================================== Helpers

    private List<TemplateField> resolveTemplate(String gameSystemId, boolean npc) {
        if (gameSystemId == null || gameSystemId.isBlank()) return List.of();
        try {
            List<TemplateField> fields = gameSystemRepo.findById(Long.parseLong(gameSystemId))
                    .map(gs -> npc ? gs.getNpcTemplate() : gs.getEnemyTemplate())
                    .orElse(null);
            return fields != null ? fields : List.of();
        } catch (NumberFormatException ex) {
            return List.of();
        }
    }

    private static List<TemplateField> fieldsOf(TemplateJpaEntity t) {
        return t != null ? t.getFields() : null;
    }

    /**
     * CSS final : en-tete courant (nom de la campagne), format de page (taille, marges,
     * corps du texte) et, en mode impression, la feuille sans aplats ajoutee en dernier.
     */
    // S125 : faux positif — commentaire explicatif (prose), pas de code mort.
    @SuppressWarnings("java:S125")
    private static String cssFor(String campaignName, PdfExportOptions opt) {
        String header = campaignName == null ? "" : campaignName.trim();
        if (header.length() > 70) header = header.substring(0, 69) + "…";
        PdfExportOptions.PageFormat f = opt.format();
        String margins = cm(f.marginTopCm) + " " + cm(f.marginSideCm) + " " + cm(f.marginBottomCm);
        // Echappement CSS (chaine entre quotes) PUIS XML : le CSS vit dans <style>,
        // du PCDATA — un '&' ou '<' brut casserait le parse du document entier.
        String headerCss = esc(header.replace("\\", "\\\\").replace("'", "\\'"));
        if (opt.parchment()) return parchmentCss(headerCss, margins, opt);
        String css = CSS.replace("__HEADER__", headerCss)
                .replace("__PAGE_SIZE__", f.cssSize)
                .replace("__PAGE_MARGIN__", margins)
                .replace("__BODY_PT__", String.format(Locale.ROOT, "%.1fpt", f.bodyPt));
        if (f == PdfExportOptions.PageFormat.A5) css += A5_CSS;
        if (f == PdfExportOptions.PageFormat.A4) {
            css += EDITORIAL_CSS.replace("__HEADER__", headerCss);
        }
        return opt.printFriendly() ? css + PRINT_CSS : css;
    }

    /**
     * CSS du theme Parchemin : la feuille de base (structure, sauts de page) dont les polices
     * sont remplacees, puis l'habillage, les ajustements A5 et, en mode impression, le retrait
     * des aplats. Les feuilles du theme classique (edition A4, impression) ne sont pas reprises.
     */
    private static String parchmentCss(String headerCss, String margins, PdfExportOptions opt) {
        PdfExportOptions.PageFormat f = opt.format();
        String text = "'" + FONT_PARCHMENT_TEXT + "', '" + FONT_SERIF + "', '" + FONT_SANS + "', serif";
        String css = (CSS + PARCHMENT_CSS).replace("__HEADER__", headerCss)
                .replace("__PAGE_SIZE__", f.cssSize)
                .replace("__PAGE_MARGIN__", margins)
                .replace("__BODY_PT__", String.format(Locale.ROOT, "%.1fpt", f.bodyPt * PARCHMENT_BODY_SCALE))
                .replace("'" + FONT_SERIF + "', serif", text)
                .replace("'" + FONT_SANS + "', sans-serif", text)
                .replace("__TITLE_FONT__", "'" + FONT_PARCHMENT_TITLE + "', '" + FONT_SERIF + "', serif")
                .replace("__PAGE_W__", PdfFigures.len(f.widthCm))
                .replace("__PLATE_H__", PdfFigures.len(f.heightCm - PdfFigures.PLATE_SLACK_CM));
        if (f == PdfExportOptions.PageFormat.A5) css += PARCHMENT_A5_CSS;
        return opt.printFriendly() ? css + PARCHMENT_PRINT_CSS : css;
    }

    // CSS print (CSS 2.1 + paged media supporte par openhtmltopdf : pas de flexbox/grid).
    // Polices de base PDF : serif (Times) pour le texte courant — plus lisible en long —,
    // sans-serif (Helvetica) pour titres, libelles et tables.
    // ATTENTION : ce CSS vit dans <style> (PCDATA XML) — jamais de '&' ici, meme en commentaire.
    // Contenu dans resources/pdf/export.css (extrait pour alleger cette classe).
    // S125 : faux positif — le bloc ci-dessus est de la prose explicative, pas du code mort.
    @SuppressWarnings("java:S125")
    private static final String CSS = loadCss("/pdf/export.css");
    /** Surcharges « impression » : fonds blancs, filets conserves (economie d'encre). */
    private static final String PRINT_CSS = loadCss("/pdf/export-print.css");
    /** Surcharges A5 : couverture et titres resserres pour une page etroite. */
    private static final String A5_CSS = loadCss("/pdf/export-a5.css");
    private static final String EDITORIAL_CSS = loadCss("/pdf/export-editorial.css");
    /** Theme Parchemin : habillage, ajustements A5 et variante impression (sans aplats). */
    private static final String PARCHMENT_CSS = loadCss("/pdf/export-parchment.css");
    private static final String PARCHMENT_A5_CSS = loadCss("/pdf/export-parchment-a5.css");
    private static final String PARCHMENT_PRINT_CSS = loadCss("/pdf/export-parchment-print.css");

    private static String loadCss(String resource) {
        try (InputStream in = PdfExportService.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Ressource " + resource + " introuvable dans le classpath");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Impossible de charger le CSS d'export PDF", e);
        }
    }
}
