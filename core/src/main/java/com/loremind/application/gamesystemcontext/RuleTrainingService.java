package com.loremind.application.gamesystemcontext;

import com.loremind.domain.campaigncontext.Campaign;
import com.loremind.domain.campaigncontext.bestiary.Enemy;
import com.loremind.domain.campaigncontext.ports.ArcRepository;
import com.loremind.domain.campaigncontext.ports.CampaignRepository;
import com.loremind.domain.campaigncontext.ports.ChapterRepository;
import com.loremind.domain.campaigncontext.ports.EnemyRepository;
import com.loremind.domain.campaigncontext.ports.SceneRepository;
import com.loremind.domain.campaigncontext.structure.Arc;
import com.loremind.domain.campaigncontext.structure.ArcType;
import com.loremind.domain.campaigncontext.structure.Chapter;
import com.loremind.domain.campaigncontext.structure.Room;
import com.loremind.domain.campaigncontext.structure.Scene;
import com.loremind.domain.campaigncontext.structure.SceneType;
import com.loremind.domain.gamesystemcontext.GameSystem;
import com.loremind.domain.gamesystemcontext.RuleDrill;
import com.loremind.domain.gamesystemcontext.RuleDrillReview;
import com.loremind.domain.gamesystemcontext.ports.GameSystemRepository;
import com.loremind.domain.gamesystemcontext.ports.RuleTrainingCoach;
import com.loremind.domain.gamesystemcontext.ports.RuleTrainingCoach.DrillCandidate;
import com.loremind.domain.gamesystemcontext.ports.RuleTrainingCoach.SceneBrief;
import com.loremind.domain.shared.ports.CurrentLanguage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntUnaryOperator;

/**
 * Entraînement aux règles : le MJ tranche des situations tirées de ses scènes, puis lit un
 * corrigé qui cite les règles de son système.
 * <p>
 * Une série se prépare en UN appel à l'IA (situations et corrigés ensemble) ; la comparaison
 * d'une réponse écrite est un second appel, facultatif. Rien n'est enregistré.
 * <p>
 * Garde-fou central : une situation n'est gardée que si l'extrait cité se retrouve mot pour
 * mot (aux espaces, à la casse et à la mise en forme près) dans une section de règles
 * envoyée. L'extrait affiché vient donc toujours des règles du MJ ; seule la lecture qu'en
 * fait l'IA reste à relire.
 */
@Service
public class RuleTrainingService {

    /** Taille totale des règles envoyées (~6 000 jetons), comme pour la proposition de fiche. */
    static final int MAX_RULES_CHARS = 24_000;
    /** Part maximale d'une section : au-delà, elle est parcourue par morceaux d'une série à l'autre. */
    static final int MAX_SECTION_CHARS = 9_000;
    /** En dessous, un reste de budget ne vaut pas un extrait tronqué de plus. */
    static final int MIN_WINDOW_CHARS = 400;

    static final int DRILL_COUNT = 5;
    static final int MAX_DRILLS = 8;
    static final int MAX_SCENES = 8;
    static final int MAX_SCENE_CHARS = 1_500;
    static final int MAX_SCENE_FIELD_CHARS = 400;
    static final int MAX_AVOIDED = 10;
    static final int MAX_ANSWER_CHARS = 2_000;

    /** Un extrait plus court ne prouve rien (« un jet », « 1d6 »). */
    static final int MIN_EXCERPT_CHARS = 25;
    /** Un extrait plus long n'est plus une citation, c'est la section recopiée. */
    static final int MAX_EXCERPT_CHARS = 1_500;
    /** Morceau minimal d'un extrait coupé par des points de suspension. */
    static final int MIN_FRAGMENT_CHARS = 12;

    /**
     * Sections conseillées selon le type de scène (comparaison par {@code contains} sur le
     * titre en minuscules, comme {@link com.loremind.domain.gamesystemcontext.GenerationIntent}).
     */
    private static final Map<SceneType, Set<String>> FOCUS = new EnumMap<>(SceneType.class);

    static {
        FOCUS.put(SceneType.ENCOUNTER, Set.of("combat", "monstre", "monster", "créature", "creature",
                "ennemi", "enemy", "adversaire", "bestiaire", "bestiary", "état", "etat", "condition",
                "blessure", "dégât", "degat", "damage", "initiative"));
        FOCUS.put(SceneType.LOCATION, Set.of("exploration", "déplacement", "deplacement", "movement",
                "voyage", "travel", "piège", "piege", "trap", "perception", "environnement",
                "environment", "danger", "hazard", "lumière", "light"));
        FOCUS.put(SceneType.NPC, Set.of("social", "interaction", "pnj", "npc", "compétence",
                "competence", "skill", "réaction", "reaction", "influence"));
        FOCUS.put(SceneType.EVENT, Set.of("compétence", "competence", "skill", "test", "jet",
                "résolution", "resolution", "action"));
        FOCUS.put(SceneType.REVELATION, Set.of("enquête", "enquete", "investigation", "compétence",
                "competence", "skill", "perception", "indice", "clue", "connaissance", "knowledge"));
        FOCUS.put(SceneType.GENERIC, Set.of("résolution", "resolution", "test", "jet", "compétence",
                "competence", "skill", "action", "base", "core", "système", "systeme", "mécanique",
                "mecanique", "mechanic"));
    }

    public enum Status { READY, NO_SYSTEM, NO_RULES }

    /**
     * Section de règles proposée au choix. {@code suggestedFor} : types de scène qui la
     * précochent. {@code otherLanguage} : rédigée dans l'autre langue que l'interface, donc
     * masquée tant que le MJ ne demande pas à la voir.
     */
    public record SectionInfo(String title, int chars, List<SceneType> suggestedFor, boolean otherLanguage) {}

    /** Sections des règles ({@code titre → texte}) et titres de celles rédigées dans l'autre langue. */
    record Rules(Map<String, String> sections, Set<String> otherLanguage) {}

    public record SceneInfo(String id, String name, SceneType type) {}

    /** Aventure (ou espace de scènes d'une quête annexe) et ses scènes, dans l'ordre de la campagne. */
    public record AdventureInfo(String id, String arcId, String name, boolean sideQuest, List<SceneInfo> scenes) {}

    /** Ce que l'écran propose avant une série. */
    public record Options(Status status, String gameSystemId, String gameSystemName,
                          List<SectionInfo> sections, List<AdventureInfo> adventures) {}

    /** Une série. {@code dropped} : situations écartées parce que leur extrait ne figurait pas dans les règles. */
    public record Series(String gameSystemName, List<RuleDrill> drills, List<String> sections, int dropped) {}

    private final CampaignRepository campaignRepository;
    private final ArcRepository arcRepository;
    private final ChapterRepository chapterRepository;
    private final SceneRepository sceneRepository;
    private final EnemyRepository enemyRepository;
    private final GameSystemRepository gameSystemRepository;
    private final CurrentLanguage currentLanguage;
    private final RuleTrainingCoach coach;
    /** Choisit le morceau d'une section trop longue (borne exclusive → rang). */
    private final IntUnaryOperator windowPicker;

    @Autowired
    public RuleTrainingService(CampaignRepository campaignRepository, ArcRepository arcRepository,
                               ChapterRepository chapterRepository, SceneRepository sceneRepository,
                               EnemyRepository enemyRepository, GameSystemRepository gameSystemRepository,
                               CurrentLanguage currentLanguage, RuleTrainingCoach coach) {
        this(campaignRepository, arcRepository, chapterRepository, sceneRepository, enemyRepository,
                gameSystemRepository, currentLanguage, coach,
                bound -> ThreadLocalRandom.current().nextInt(bound));
    }

    RuleTrainingService(CampaignRepository campaignRepository, ArcRepository arcRepository,
                        ChapterRepository chapterRepository, SceneRepository sceneRepository,
                        EnemyRepository enemyRepository, GameSystemRepository gameSystemRepository,
                        CurrentLanguage currentLanguage, RuleTrainingCoach coach,
                        IntUnaryOperator windowPicker) {
        this.campaignRepository = campaignRepository;
        this.arcRepository = arcRepository;
        this.chapterRepository = chapterRepository;
        this.sceneRepository = sceneRepository;
        this.enemyRepository = enemyRepository;
        this.gameSystemRepository = gameSystemRepository;
        this.currentLanguage = currentLanguage;
        this.coach = coach;
        this.windowPicker = windowPicker;
    }

    // --- Ce que l'écran propose ---------------------------------------------------------------

    /**
     * @throws IllegalArgumentException si la campagne est inconnue
     */
    public Options options(String campaignId) {
        Campaign campaign = campaign(campaignId);
        List<AdventureInfo> adventures = adventures(campaignId);
        Optional<GameSystem> system = system(campaign);
        if (system.isEmpty()) {
            return new Options(Status.NO_SYSTEM, null, "", List.of(), adventures);
        }
        GameSystem gs = system.get();
        Rules rules = rules(gs);
        List<SectionInfo> sections = rules.sections().entrySet().stream()
                .map(e -> new SectionInfo(e.getKey(), e.getValue().length(), suggestedFor(e.getKey()),
                        rules.otherLanguage().contains(e.getKey())))
                .toList();
        return new Options(sections.isEmpty() ? Status.NO_RULES : Status.READY,
                gs.getId(), nz(gs.getName()), sections, adventures);
    }

    private List<AdventureInfo> adventures(String campaignId) {
        List<Arc> arcs = new ArrayList<>(arcRepository.findByCampaignId(campaignId));
        arcs.sort(Comparator.comparingInt(Arc::getOrder));
        List<AdventureInfo> out = new ArrayList<>();
        for (Arc arc : arcs) {
            List<Chapter> chapters = new ArrayList<>(chapterRepository.findByArcId(arc.getId()));
            chapters.sort(Comparator.comparingInt(Chapter::getOrder));
            for (Chapter chapter : chapters) {
                List<Scene> scenes = new ArrayList<>(sceneRepository.findByChapterId(chapter.getId()));
                if (scenes.isEmpty()) continue;
                scenes.sort(Comparator.comparingInt(Scene::getOrder));
                out.add(new AdventureInfo(chapter.getId(), arc.getId(), nz(chapter.getName()),
                        arc.getType() == ArcType.SYSTEM,
                        scenes.stream().map(s -> new SceneInfo(s.getId(), nz(s.getName()), typeOf(s))).toList()));
            }
        }
        return out;
    }

    private static List<SceneType> suggestedFor(String title) {
        String lower = title.toLowerCase(Locale.ROOT);
        return FOCUS.entrySet().stream()
                .filter(e -> e.getValue().stream().anyMatch(lower::contains))
                .map(Map.Entry::getKey)
                .toList();
    }

    // --- Une série ---------------------------------------------------------------------------

    /**
     * Prépare une série.
     *
     * @param sceneIds      scènes qui servent de décor (aucune : situations générales)
     * @param sectionTitles sections à travailler, par ordre de priorité (aucune : sections
     *                      conseillées pour ces scènes, à défaut toutes, parmi celles rédigées
     *                      dans la langue de l'interface)
     * @param avoid         situations déjà posées, à ne pas reposer
     * @throws IllegalArgumentException si la campagne est inconnue, sans système ou sans règles
     */
    public Series prepare(String campaignId, List<String> sceneIds, List<String> sectionTitles, List<String> avoid) {
        Campaign campaign = campaign(campaignId);
        GameSystem gs = system(campaign)
                .orElseThrow(() -> new IllegalArgumentException("Cette campagne n'a pas de système de jeu."));
        Rules rules = rules(gs);
        Map<String, String> all = rules.sections();
        if (all.isEmpty()) {
            throw new IllegalArgumentException("Ce système de jeu n'a pas encore de règles.");
        }
        List<Scene> scenes = scenesOf(campaignId, sceneIds);
        Map<String, String> sent = selectSections(all,
                wantedTitles(all, sectionTitles, scenes, rules.otherLanguage()), windowPicker);
        List<SceneBrief> briefs = scenes.stream().map(this::brief).toList();

        List<DrillCandidate> candidates = coach.prepare(nz(gs.getName()), sent, briefs, DRILL_COUNT, clean(avoid));
        List<RuleDrill> drills = inLanguage(validate(candidates, sent, scenes), rules.otherLanguage(),
                currentLanguage.get());
        int received = candidates == null ? 0 : candidates.size();
        return new Series(nz(gs.getName()), drills, List.copyOf(sent.keySet()), Math.max(0, received - drills.size()));
    }

    /**
     * Titres demandés qui existent ; à défaut ceux conseillés pour ces scènes ; à défaut tous.
     * Une section rédigée dans l'autre langue n'est prise que si elle est demandée.
     */
    static List<String> wantedTitles(Map<String, String> all, List<String> requested, List<Scene> scenes,
                                     Set<String> otherLanguage) {
        List<String> wanted = new ArrayList<>();
        for (String title : requested == null ? List.<String>of() : requested) {
            findTitle(all.keySet(), title).filter(t -> !wanted.contains(t)).ifPresent(wanted::add);
        }
        if (!wanted.isEmpty()) return wanted;

        Set<SceneType> types = new LinkedHashSet<>();
        scenes.forEach(s -> types.add(typeOf(s)));
        if (types.isEmpty()) types.add(SceneType.GENERIC);
        List<String> offered = all.keySet().stream().filter(t -> !otherLanguage.contains(t)).toList();
        for (String title : offered) {
            if (suggestedFor(title).stream().anyMatch(types::contains)) wanted.add(title);
        }
        return wanted.isEmpty() ? new ArrayList<>(offered) : wanted;
    }

    /**
     * Titres des sections rédigées dans l'autre langue que l'interface. Aucun si toutes le
     * sont : des règles qui n'existent que dans une langue restent proposées en entier.
     */
    static Set<String> otherLanguageTitles(Map<String, String> sections, String language) {
        String wanted = RulesLanguage.of(language);
        Set<String> other = new LinkedHashSet<>();
        sections.forEach((title, content) -> {
            if (RulesLanguage.detect(content).filter(found -> !found.equals(wanted)).isPresent()) other.add(title);
        });
        return other.size() == sections.size() ? Set.of() : other;
    }

    /**
     * Sections envoyées, dans l'ordre demandé et dans la limite du budget. Une section trop
     * longue n'envoie qu'un de ses morceaux : la série suivante en verra un autre.
     */
    static Map<String, String> selectSections(Map<String, String> all, List<String> ordered, IntUnaryOperator picker) {
        Map<String, String> selected = new LinkedHashMap<>();
        int remaining = MAX_RULES_CHARS;
        for (String title : ordered) {
            String content = all.get(title);
            if (content == null || content.isBlank()) continue;
            int allowed = Math.min(MAX_SECTION_CHARS, remaining);
            if (content.length() > allowed) {
                if (allowed < MIN_WINDOW_CHARS) break;
                List<String> windows = windows(content, allowed);
                content = windows.get(Math.floorMod(picker.applyAsInt(windows.size()), windows.size()));
            }
            selected.put(title, content);
            remaining -= content.length();
            if (remaining <= 0) break;
        }
        return selected;
    }

    /** Découpe un texte en morceaux d'au plus {@code max} caractères, aux lignes vides si possible. */
    static List<String> windows(String content, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String paragraph : content.split("\\n\\s*\\n")) {
            String p = paragraph.strip();
            if (p.isEmpty()) continue;
            if (current.length() > 0 && current.length() + 2 + p.length() > max) {
                out.add(current.toString());
                current.setLength(0);
            }
            while (p.length() > max) {
                if (current.length() > 0) {
                    out.add(current.toString());
                    current.setLength(0);
                }
                out.add(p.substring(0, max));
                p = p.substring(max).strip();
            }
            if (p.isEmpty()) continue;
            if (current.length() > 0) current.append("\n\n");
            current.append(p);
        }
        if (current.length() > 0) out.add(current.toString());
        return out.isEmpty() ? List.of(content.substring(0, Math.min(max, content.length()))) : out;
    }

    // --- Tri de la réponse -------------------------------------------------------------------

    /**
     * Garde les situations dont l'extrait figure dans une section envoyée. La section annoncée
     * est corrigée si l'extrait se trouve dans une autre ; une situation sans extrait retrouvé,
     * ou posée deux fois, est écartée.
     */
    static List<RuleDrill> validate(List<DrillCandidate> candidates, Map<String, String> sent, List<Scene> scenes) {
        Map<String, String> normalized = new LinkedHashMap<>();
        sent.forEach((title, content) -> normalized.put(title, normalize(content)));

        List<RuleDrill> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (DrillCandidate c : candidates == null ? List.<DrillCandidate>of() : candidates) {
            if (out.size() >= MAX_DRILLS) break;
            if (c == null || isBlank(c.situation()) || isBlank(c.ruling()) || isBlank(c.excerpt())) continue;
            String excerpt = c.excerpt().strip();
            if (excerpt.length() > MAX_EXCERPT_CHARS) continue;
            Optional<String> section = locate(excerpt, c.section(), normalized);
            if (section.isEmpty()) continue;
            String situation = c.situation().strip();
            if (!seen.add(situation.toLowerCase(Locale.ROOT))) continue;

            Scene scene = c.scene() >= 1 && c.scene() <= scenes.size() ? scenes.get(c.scene() - 1) : null;
            out.add(new RuleDrill(scene == null ? null : scene.getId(), scene == null ? "" : nz(scene.getName()),
                    situation, section.get(), excerpt, c.ruling().strip()));
        }
        return out;
    }

    /**
     * Écarte les situations dont la citation est rédigée dans l'autre langue que l'interface
     * (un passage resté en version originale dans une section traduite). Les sections que le
     * MJ a choisies en sachant qu'elles sont dans l'autre langue ne sont pas concernées.
     */
    static List<RuleDrill> inLanguage(List<RuleDrill> drills, Set<String> otherLanguage, String language) {
        String wanted = RulesLanguage.of(language);
        return drills.stream()
                .filter(d -> otherLanguage.contains(d.section())
                        || RulesLanguage.detect(d.excerpt()).filter(found -> !found.equals(wanted)).isEmpty())
                .toList();
    }

    /** Section qui contient l'extrait : celle annoncée d'abord, sinon la première autre. */
    private static Optional<String> locate(String excerpt, String announced, Map<String, String> normalized) {
        Optional<String> first = findTitle(normalized.keySet(), announced);
        if (first.isPresent() && contains(normalized.get(first.get()), excerpt)) return first;
        return normalized.entrySet().stream()
                .filter(e -> contains(e.getValue(), excerpt))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    /**
     * L'extrait figure-t-il dans le texte (déjà normalisé) ? Un extrait coupé par des points de
     * suspension est accepté si ses morceaux s'y suivent dans l'ordre.
     */
    static boolean contains(String normalizedText, String excerpt) {
        int total = 0;
        int from = 0;
        for (String part : excerpt.split("\\[\\s*(?:…|\\.{3})\\s*]|…|\\.{3}")) {
            String fragment = normalize(part);
            if (fragment.length() < MIN_FRAGMENT_CHARS) continue;
            int at = normalizedText.indexOf(fragment, from);
            if (at < 0) return false;
            from = at + fragment.length();
            total += fragment.length();
        }
        return total >= MIN_EXCERPT_CHARS;
    }

    /**
     * Texte ramené à ce qui se lit : minuscules, mise en forme markdown et guillemets retirés,
     * apostrophes et espaces unifiés. Un modèle qui recopie « **Garde** » en « Garde » cite
     * fidèlement ; un modèle qui reformule ne passe pas.
     */
    static String normalize(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length());
        boolean space = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '’' || ch == '‘' || ch == 'ʼ') ch = '\'';
            if (ch == '*' || ch == '_' || ch == '`' || ch == '#' || ch == '>' || ch == '|'
                    || ch == '"' || ch == '«' || ch == '»' || ch == '“' || ch == '”') {
                ch = ' ';
            }
            if (Character.isWhitespace(ch) || Character.isSpaceChar(ch)) {
                space = sb.length() > 0;
                continue;
            }
            if (space) {
                sb.append(' ');
                space = false;
            }
            sb.append(Character.toLowerCase(ch));
        }
        return sb.toString();
    }

    // --- Comparaison d'une réponse -----------------------------------------------------------

    /**
     * Compare la décision écrite par le MJ aux règles de la section et au corrigé.
     *
     * @throws IllegalArgumentException si la réponse est vide, ou si la section n'existe plus
     */
    public RuleDrillReview review(String campaignId, String section, String situation,
                                  String excerpt, String ruling, String answer) {
        if (isBlank(answer) || isBlank(situation)) {
            throw new IllegalArgumentException("Écrivez votre décision avant de la comparer.");
        }
        GameSystem gs = system(campaign(campaignId))
                .orElseThrow(() -> new IllegalArgumentException("Cette campagne n'a pas de système de jeu."));
        Map<String, String> all = rules(gs).sections();
        String title = findTitle(all.keySet(), section)
                .orElseThrow(() -> new IllegalArgumentException("Cette section n'existe plus dans les règles."));
        String trimmed = answer.strip();
        return coach.review(nz(gs.getName()), title, windowAround(all.get(title), nz(excerpt)),
                situation.strip(), nz(excerpt).strip(), nz(ruling).strip(),
                trimmed.length() > MAX_ANSWER_CHARS ? trimmed.substring(0, MAX_ANSWER_CHARS) : trimmed);
    }

    /** La section entière si elle tient, sinon son morceau qui contient l'extrait (à défaut le premier). */
    static String windowAround(String content, String excerpt) {
        if (content.length() <= MAX_SECTION_CHARS) return content;
        List<String> windows = windows(content, MAX_SECTION_CHARS);
        return windows.stream()
                .filter(w -> contains(normalize(w), excerpt))
                .findFirst()
                .orElse(windows.get(0));
    }

    // --- Chargement --------------------------------------------------------------------------

    private Campaign campaign(String campaignId) {
        return campaignRepository.findById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campagne inconnue : " + campaignId));
    }

    private Optional<GameSystem> system(Campaign campaign) {
        return campaign.getGameSystemId() == null || campaign.getGameSystemId().isBlank()
                ? Optional.empty()
                : gameSystemRepository.findById(campaign.getGameSystemId());
    }

    /**
     * Sections non vides des règles, prises dans l'onglet de la langue de l'interface (repli
     * sur l'autre s'il est vide), avec celles dont le texte est en réalité dans l'autre langue.
     */
    private Rules rules(GameSystem gs) {
        String language = currentLanguage.get();
        Map<String, String> sections = new LinkedHashMap<>();
        GameSystemContextBuilder.parseH2Sections(gs.rulesFor(language)).forEach((title, content) -> {
            if (!isBlank(title) && !isBlank(content)) sections.put(title, content);
        });
        return new Rules(sections, otherLanguageTitles(sections, language));
    }

    /** Scènes demandées qui appartiennent bien à la campagne, dans l'ordre demandé, sans doublon. */
    private List<Scene> scenesOf(String campaignId, List<String> sceneIds) {
        List<Scene> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String id : sceneIds == null ? List.<String>of() : sceneIds) {
            if (out.size() >= MAX_SCENES) break;
            if (id == null || !seen.add(id)) continue;
            sceneRepository.findById(id).filter(s -> belongsTo(s, campaignId)).ifPresent(out::add);
        }
        return out;
    }

    private boolean belongsTo(Scene scene, String campaignId) {
        return Optional.ofNullable(scene.getChapterId())
                .flatMap(chapterRepository::findById)
                .map(Chapter::getArcId)
                .flatMap(arcRepository::findById)
                .map(arc -> Objects.equals(arc.getCampaignId(), campaignId))
                .orElse(false);
    }

    // --- Résumé d'une scène ------------------------------------------------------------------

    /** Ce qu'il faut de la scène pour y situer une action : lieu, personnages, adversaires. */
    private SceneBrief brief(Scene scene) {
        StringBuilder sb = new StringBuilder();
        line(sb, "Résumé", scene.getDescription());
        line(sb, "Lieu", scene.getLocation());
        line(sb, "Moment", scene.getTiming());
        line(sb, "Ambiance", scene.getAtmosphere());
        line(sb, "Narration", scene.getPlayerNarration());
        line(sb, "Choix", scene.getChoicesConsequences());
        line(sb, "Adversaires", joinNonBlank(scene.getEnemies(), enemyNames(scene.getEnemyIds())));
        line(sb, "Tactique", scene.getTactics());
        line(sb, "Difficulté", scene.getCombatDifficulty());
        line(sb, "Pièces", rooms(scene.getRooms()));
        line(sb, "Notes du MJ", scene.getGmSecretNotes());
        String text = sb.toString().strip();
        return new SceneBrief(nz(scene.getName()), kindLabel(typeOf(scene)),
                text.length() > MAX_SCENE_CHARS ? text.substring(0, MAX_SCENE_CHARS).stripTrailing() + "…" : text);
    }

    private static void line(StringBuilder sb, String label, String value) {
        if (isBlank(value)) return;
        String v = value.strip().replaceAll("\\s+", " ");
        if (v.length() > MAX_SCENE_FIELD_CHARS) v = v.substring(0, MAX_SCENE_FIELD_CHARS).stripTrailing() + "…";
        sb.append(label).append(" : ").append(v).append('\n');
    }

    private String enemyNames(List<String> enemyIds) {
        List<String> names = new ArrayList<>();
        for (String id : enemyIds == null ? List.<String>of() : enemyIds) {
            enemyRepository.findById(id).map(Enemy::getName).filter(n -> !isBlank(n)).ifPresent(names::add);
        }
        return String.join(", ", names);
    }

    private static String rooms(List<Room> rooms) {
        List<String> parts = new ArrayList<>();
        for (Room room : rooms == null ? List.<Room>of() : rooms) {
            if (room == null || isBlank(room.getName())) continue;
            parts.add(joinNonBlank(room.getName().strip(), joinNonBlank(room.getEnemies(), room.getTraps())));
        }
        return String.join(" ; ", parts);
    }

    private static String kindLabel(SceneType type) {
        return switch (type) {
            case LOCATION -> "lieu à explorer";
            case ENCOUNTER -> "rencontre ou combat";
            case NPC -> "scène autour d'un personnage";
            case EVENT -> "événement";
            case REVELATION -> "révélation";
            case GENERIC -> "";
        };
    }

    // --- Utilitaires -------------------------------------------------------------------------

    private static SceneType typeOf(Scene scene) {
        return scene.getType() == null ? SceneType.GENERIC : scene.getType();
    }

    private static Optional<String> findTitle(Set<String> titles, String wanted) {
        if (isBlank(wanted)) return Optional.empty();
        String key = wanted.strip();
        return titles.stream().filter(t -> t.equalsIgnoreCase(key)).findFirst();
    }

    private static List<String> clean(List<String> values) {
        List<String> out = new ArrayList<>();
        for (String value : values == null ? List.<String>of() : values) {
            if (out.size() >= MAX_AVOIDED) break;
            if (!isBlank(value)) out.add(value.strip());
        }
        return out;
    }

    private static String joinNonBlank(String a, String b) {
        if (isBlank(a)) return nz(b).strip();
        if (isBlank(b)) return a.strip();
        return a.strip() + " — " + b.strip();
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
