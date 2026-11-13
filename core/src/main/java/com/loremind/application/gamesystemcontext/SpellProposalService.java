package com.loremind.application.gamesystemcontext;

import com.loremind.domain.gamesystemcontext.ports.SpellProposer;
import com.loremind.domain.gamesystemcontext.ports.SpellProposer.SpellCandidate;
import com.loremind.domain.gamesystemcontext.ports.SpellProposer.SpellField;
import com.loremind.domain.shared.template.FieldType;
import com.loremind.domain.shared.template.TemplateField;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Proposition de sorts à partir des règles : l'IA relève les sorts décrits dans UN morceau
 * de règles, et rien n'est enregistré (l'écran ajoute au catalogue les sorts que le MJ coche).
 * <p>
 * Garde-fou : un sort n'est proposé que si son nom ET le passage qu'il cite se retrouvent
 * dans le texte envoyé (à la casse, aux espaces et à la mise en forme près, comme pour
 * l'entraînement aux règles). Un sort inventé, ou importé d'un autre jeu, est écarté. La
 * description et les valeurs, elles, restent à relire.
 */
@Service
public class SpellProposalService {

    /** Un morceau plus long ferait une réponse trop longue pour être fiable : l'écran découpe avant. */
    static final int MAX_TEXT_CHARS = 12_000;
    static final int MAX_SPELLS = 60;
    static final int MAX_AVOIDED = 150;
    static final int MAX_LABEL_CHARS = 255;
    /** Un nom plus court (« Ô », « X ») se retrouverait dans n'importe quel texte. */
    static final int MIN_NAME_CHARS = 3;

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:[.,]\\d+)?");

    /** Un sort proposé, vérifié. {@code excerpt} : passage des règles retrouvé mot pour mot. */
    public record ProposedSpell(String name, String level, String school, String description,
                                Map<String, String> values, String excerpt) {}

    /** {@code dropped} : sorts écartés parce que leur nom ou leur passage ne figurait pas dans le texte. */
    public record Proposal(List<ProposedSpell> spells, int dropped) {}

    private final SpellProposer proposer;

    public SpellProposalService(SpellProposer proposer) {
        this.proposer = proposer;
    }

    /**
     * @param fields modèle de sort du système (les champs texte et nombre sont remplis)
     * @param avoid  noms déjà dans le catalogue ou déjà proposés
     * @throws IllegalArgumentException si le texte est vide ou trop long
     */
    public Proposal propose(String systemName, String sectionTitle, String text,
                            List<TemplateField> fields, List<String> avoid) {
        if (isBlank(text)) {
            throw new IllegalArgumentException("Aucun texte de règles à lire.");
        }
        if (text.length() > MAX_TEXT_CHARS) {
            throw new IllegalArgumentException("Ce morceau de règles est trop long pour être lu d'une traite.");
        }
        List<SpellField> spellFields = spellFields(fields);
        List<String> avoided = clean(avoid);
        List<SpellCandidate> candidates = proposer.extract(nz(systemName).strip(), nz(sectionTitle).strip(),
                text, spellFields, avoided);
        return validate(candidates, text, spellFields, avoided);
    }

    /** Garde les sorts dont le nom et le passage cité figurent dans le texte, sans doublon. */
    static Proposal validate(List<SpellCandidate> candidates, String text, List<SpellField> fields,
                             List<String> avoid) {
        String normalized = RuleTrainingService.normalize(text);
        Set<String> seen = new HashSet<>();
        for (String name : avoid) seen.add(key(name));

        List<ProposedSpell> out = new ArrayList<>();
        int dropped = 0;
        for (SpellCandidate c : candidates == null ? List.<SpellCandidate>of() : candidates) {
            if (out.size() >= MAX_SPELLS) break;
            if (c == null || isBlank(c.name()) || isBlank(c.description())) continue;
            String name = label(c.name());
            // Déjà connu (catalogue, morceau précédent, même réponse) : ni proposé, ni compté comme écarté.
            if (seen.contains(key(name))) continue;
            String normalizedName = RuleTrainingService.normalize(name);
            if (normalizedName.length() < MIN_NAME_CHARS || !normalized.contains(normalizedName)
                    || isBlank(c.excerpt()) || !RuleTrainingService.contains(normalized, c.excerpt())) {
                dropped++;
                continue;
            }
            seen.add(key(name));
            out.add(new ProposedSpell(name, label(c.level()), label(c.school()), c.description().strip(),
                    values(c.values(), fields), c.excerpt().strip()));
        }
        return new Proposal(out, dropped);
    }

    /**
     * Valeurs rangées sous le nom exact du champ du modèle. Une clé hors modèle est ignorée ;
     * un champ « nombre » ne garde qu'un nombre.
     */
    private static Map<String, String> values(Map<String, String> raw, List<SpellField> fields) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null) return out;
        for (SpellField field : fields) {
            raw.entrySet().stream()
                    .filter(e -> e.getKey() != null && key(e.getKey()).equals(key(field.name())))
                    .map(Map.Entry::getValue)
                    .filter(v -> !isBlank(v))
                    .map(String::strip)
                    .filter(v -> !field.number() || NUMBER.matcher(v).matches())
                    .findFirst()
                    .ifPresent(v -> out.put(field.name(), v));
        }
        return out;
    }

    /** Champs du modèle utilisables par le relevé : nommés, en texte ou en nombre. */
    private static List<SpellField> spellFields(List<TemplateField> fields) {
        List<SpellField> out = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (TemplateField field : fields == null ? List.<TemplateField>of() : fields) {
            if (field == null || isBlank(field.getName())) continue;
            if (field.getType() != null && field.getType() != FieldType.TEXT && field.getType() != FieldType.NUMBER) continue;
            String name = field.getName().strip();
            if (names.add(key(name))) out.add(new SpellField(name, field.getType() == FieldType.NUMBER));
        }
        return out;
    }

    private static List<String> clean(List<String> values) {
        List<String> out = new ArrayList<>();
        for (String value : values == null ? List.<String>of() : values) {
            if (out.size() >= MAX_AVOIDED) break;
            if (!isBlank(value)) out.add(value.strip());
        }
        return out;
    }

    private static String key(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    private static String label(String value) {
        if (isBlank(value)) return "";
        String trimmed = value.strip();
        return trimmed.length() > MAX_LABEL_CHARS ? trimmed.substring(0, MAX_LABEL_CHARS) : trimmed;
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
