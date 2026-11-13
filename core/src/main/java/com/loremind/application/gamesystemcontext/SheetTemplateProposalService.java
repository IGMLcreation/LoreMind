package com.loremind.application.gamesystemcontext;

import com.loremind.domain.gamesystemcontext.SheetFieldProposal;
import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.SheetTemplateAdvisor;
import com.loremind.domain.gamesystemcontext.ports.SheetTemplateAdvisor.Candidate;
import com.loremind.domain.shared.template.FieldType;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Propose les champs d'une fiche (PJ, PNJ, ennemi) à partir des règles d'un système.
 * <p>
 * Travaille sur les règles telles qu'elles sont affichées dans l'éditeur (enregistrées
 * ou non) : un système dont les règles viennent d'être importées, ou saisies à la main
 * depuis longtemps, en profite de la même façon. Rien n'est enregistré : la proposition
 * ne fait qu'AJOUTER des champs, que le MJ choisit un par un.
 * <p>
 * Deux garde-fous : seules les sections utiles à la fiche partent vers l'IA, dans une
 * taille bornée ; et la réponse est triée (types connus, noms uniques, listes
 * réellement remplies, plafond) avant d'atteindre l'écran.
 */
@Service
public class SheetTemplateProposalService {

    /** Taille totale des règles envoyées (~6 000 jetons, l'ordre de grandeur d'un morceau d'import). */
    static final int MAX_RULES_CHARS = 24_000;
    /** Part maximale d'une seule section : une section géante ne doit pas évincer les autres. */
    static final int MAX_SECTION_CHARS = 9_000;
    /** En dessous, un reste de budget ne vaut pas un extrait tronqué de plus. */
    static final int MIN_EXCERPT_CHARS = 400;

    static final int MAX_FIELDS = 25;
    static final int MAX_NAME_CHARS = 60;
    static final int MIN_LABELS = 2;
    static final int MAX_LABELS = 30;
    static final int MAX_LABEL_CHARS = 40;

    /** Champs que l'application gère elle-même sur toutes les fiches. */
    private static final Set<String> RESERVED_NAMES = Set.of(
            "nom", "name", "portrait", "bandeau", "header", "image", "images", "illustration");
    /** En plus, sur la fiche d'ennemi. */
    private static final Set<String> RESERVED_ENEMY_NAMES = Set.of("niveau", "level", "dossier", "folder");

    private static final Set<FieldType> PROPOSABLE_TYPES =
            Set.of(FieldType.TEXT, FieldType.NUMBER, FieldType.KEY_VALUE_LIST);

    /** Section de règles telle qu'affichée dans l'éditeur. */
    public record RuleSection(String title, String content) {}

    private final SheetTemplateAdvisor advisor;

    public SheetTemplateProposalService(SheetTemplateAdvisor advisor) {
        this.advisor = advisor;
    }

    /**
     * @throws IllegalArgumentException si aucune règle n'est fournie
     */
    public List<SheetFieldProposal> propose(SheetKind kind, String systemName,
                                            List<RuleSection> rules, List<String> existingFieldNames) {
        Map<String, String> all = mergeSections(rules);
        if (all.isEmpty()) {
            throw new IllegalArgumentException("Aucune règle à partir de laquelle proposer une fiche.");
        }
        Map<String, String> selected = selectSections(all, kind);
        List<Candidate> candidates = advisor.propose(
                kind, systemName == null ? "" : systemName.trim(), selected, cleanNames(existingFieldNames));
        return validate(candidates, kind, selected.keySet());
    }

    // --- Choix des sections envoyées ---------------------------------------------------------

    /** Sections non vides, ordre préservé ; deux sections de même titre sont réunies. */
    static Map<String, String> mergeSections(List<RuleSection> rules) {
        Map<String, String> merged = new LinkedHashMap<>();
        Map<String, String> canonical = new LinkedHashMap<>();
        for (RuleSection section : rules == null ? List.<RuleSection>of() : rules) {
            if (section == null || isBlank(section.title()) || isBlank(section.content())) continue;
            String title = section.title().trim();
            String key = canonical.computeIfAbsent(title.toLowerCase(Locale.ROOT), k -> title);
            merged.merge(key, section.content().strip(), (a, b) -> a + "\n\n" + b);
        }
        return merged;
    }

    /**
     * Sections utiles à la fiche, par ordre de priorité, dans la limite du budget. Si aucun
     * titre ne correspond (règles découpées avec des titres maison), toutes les sections sont
     * candidates, dans l'ordre du document.
     */
    static Map<String, String> selectSections(Map<String, String> all, SheetKind kind) {
        List<String> ordered = new ArrayList<>();
        for (Set<String> aliases : kind.sectionAliases()) {
            for (String title : all.keySet()) {
                String lower = title.toLowerCase(Locale.ROOT);
                if (!ordered.contains(title) && aliases.stream().anyMatch(lower::contains)) {
                    ordered.add(title);
                }
            }
        }
        if (ordered.isEmpty()) {
            ordered.addAll(all.keySet());
        }

        Map<String, String> selected = new LinkedHashMap<>();
        int remaining = MAX_RULES_CHARS;
        for (String title : ordered) {
            String content = all.get(title);
            int allowed = Math.min(MAX_SECTION_CHARS, remaining);
            if (content.length() > allowed) {
                if (allowed < MIN_EXCERPT_CHARS) break;
                content = truncate(content, allowed);
            }
            selected.put(title, content);
            remaining -= content.length();
            if (remaining <= 0) break;
        }
        return selected;
    }

    /** Coupe au dernier saut de ligne avant la limite (à défaut, à la limite) et le signale. */
    private static String truncate(String content, int max) {
        int cut = content.lastIndexOf('\n', max);
        if (cut < max / 2) cut = max;
        return content.substring(0, cut).stripTrailing() + "\n[…]";
    }

    // --- Tri de la réponse ------------------------------------------------------------------

    /**
     * Garde les champs utilisables : type proposable, nom court, unique et non réservé, liste
     * de valeurs réellement remplie. La source n'est conservée que si elle désigne une section
     * envoyée. Plafonné à {@link #MAX_FIELDS}.
     */
    static List<SheetFieldProposal> validate(List<Candidate> candidates, SheetKind kind, Set<String> sentTitles) {
        List<SheetFieldProposal> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Candidate c : candidates == null ? List.<Candidate>of() : candidates) {
            if (out.size() >= MAX_FIELDS) break;
            if (c == null || isBlank(c.name())) continue;
            String name = c.name().trim().replaceAll("\\s+", " ");
            String key = name.toLowerCase(Locale.ROOT);
            FieldType type = parseType(c.type());
            if (type == null || name.length() > MAX_NAME_CHARS || isReserved(key, kind) || seen.contains(key)) {
                continue;
            }
            List<String> labels = type == FieldType.KEY_VALUE_LIST ? cleanLabels(c.labels()) : List.of();
            if (type == FieldType.KEY_VALUE_LIST && labels.size() < MIN_LABELS) continue;
            seen.add(key);
            out.add(new SheetFieldProposal(name, type, labels, matchSource(c.source(), sentTitles)));
        }
        return out;
    }

    private static FieldType parseType(String raw) {
        if (raw == null) return null;
        try {
            FieldType type = FieldType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            return PROPOSABLE_TYPES.contains(type) ? type : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isReserved(String lowerName, SheetKind kind) {
        return RESERVED_NAMES.contains(lowerName)
                || (kind == SheetKind.ENEMY && RESERVED_ENEMY_NAMES.contains(lowerName));
    }

    private static List<String> cleanLabels(List<String> labels) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String label : labels == null ? List.<String>of() : labels) {
            if (out.size() >= MAX_LABELS) break;
            if (isBlank(label)) continue;
            String clean = label.trim().replaceAll("\\s+", " ");
            if (clean.length() <= MAX_LABEL_CHARS && seen.add(clean.toLowerCase(Locale.ROOT))) {
                out.add(clean);
            }
        }
        return out;
    }

    private static String matchSource(String source, Set<String> sentTitles) {
        if (isBlank(source)) return "";
        String wanted = source.trim();
        return sentTitles.stream().filter(t -> t.equalsIgnoreCase(wanted)).findFirst().orElse("");
    }

    private static List<String> cleanNames(List<String> names) {
        List<String> out = new ArrayList<>();
        for (String name : names == null ? List.<String>of() : names) {
            if (!isBlank(name)) out.add(name.trim());
        }
        return out;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
