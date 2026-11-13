package com.loremind.application.gamesystemcontext;

import com.loremind.domain.gamesystemcontext.GameSystem;
import com.loremind.domain.gamesystemcontext.Spell;
import com.loremind.domain.gamesystemcontext.ports.GameSystemRepository;
import com.loremind.domain.gamesystemcontext.ports.SpellRepository;
import com.loremind.domain.shared.template.FieldType;
import com.loremind.domain.shared.template.TemplateField;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Catalogue de sorts d'un système de jeu : les sorts eux-mêmes, et le « modèle de sort »
 * (champs propres au système : portée, durée, coût…).
 * <p>
 * L'écran d'édition d'un système enregistre tout d'un coup : le catalogue est donc remplacé
 * en bloc. Un sort envoyé avec son identifiant est mis à jour (son identifiant reste stable),
 * un sort sans identifiant est créé, un sort absent de l'envoi est supprimé.
 */
@Service
public class SpellCatalogService {

    /** Garde-fou : au-delà, l'envoi est une erreur (aucun livre n'en compte autant). */
    static final int MAX_SPELLS = 3_000;
    /** Longueur des colonnes nom, niveau et école. */
    static final int MAX_LABEL_CHARS = 255;

    /** Ce qu'un sort porte à l'enregistrement. {@code id} null = nouveau sort. */
    public record SpellData(String id, String name, String level, String school, String description,
                            Map<String, String> values) {}

    /** Le modèle de sort du système et ses sorts, dans l'ordre du catalogue. */
    public record Catalog(List<TemplateField> template, List<Spell> spells) {}

    private final GameSystemRepository gameSystemRepository;
    private final SpellRepository spellRepository;

    public SpellCatalogService(GameSystemRepository gameSystemRepository, SpellRepository spellRepository) {
        this.gameSystemRepository = gameSystemRepository;
        this.spellRepository = spellRepository;
    }

    /**
     * @throws IllegalArgumentException si le système est inconnu
     */
    public Catalog get(String gameSystemId) {
        GameSystem gs = system(gameSystemId);
        return new Catalog(List.copyOf(gs.getSpellTemplate()), spellRepository.findByGameSystemId(gs.getId()));
    }

    /**
     * Remplace le modèle de sort et le catalogue du système.
     *
     * @throws IllegalArgumentException si le système est inconnu, si le modèle a un champ sans
     *                                  nom, en double ou d'un type autre que texte ou nombre, ou
     *                                  si un sort n'a pas de nom
     */
    @Transactional
    public Catalog replace(String gameSystemId, List<TemplateField> template, List<SpellData> spells) {
        GameSystem gs = system(gameSystemId);
        List<SpellData> incoming = spells == null ? List.of() : spells;
        if (incoming.size() > MAX_SPELLS) {
            throw new IllegalArgumentException("Un catalogue ne peut pas dépasser " + MAX_SPELLS + " sorts.");
        }
        for (SpellData data : incoming) {
            if (data == null || isBlank(data.name())) {
                throw new IllegalArgumentException("Un sort n'a pas de nom.");
            }
        }
        gs.replaceSpellTemplate(supported(template));
        gs = gameSystemRepository.save(gs);

        Map<String, Spell> existing = new LinkedHashMap<>();
        spellRepository.findByGameSystemId(gs.getId()).forEach(s -> existing.put(s.getId(), s));

        List<Spell> saved = new ArrayList<>();
        Set<String> kept = new HashSet<>();
        for (int i = 0; i < incoming.size(); i++) {
            SpellData data = incoming.get(i);
            // Un identifiant inconnu, d'un autre système ou déjà vu dans l'envoi : nouveau sort.
            Spell current = data.id() != null && kept.add(data.id()) ? existing.get(data.id()) : null;
            Spell spell = current != null ? current : Spell.builder().gameSystemId(gs.getId()).build();
            spell.setName(label(data.name()));
            spell.setLevel(label(data.level()));
            spell.setSchool(label(data.school()));
            spell.setDescription(isBlank(data.description()) ? null : data.description().strip());
            spell.setValues(cleanValues(data.values()));
            spell.setOrder(i);
            saved.add(spellRepository.save(spell));
        }
        Set<String> savedIds = new HashSet<>();
        saved.forEach(s -> savedIds.add(s.getId()));
        existing.keySet().stream().filter(id -> !savedIds.contains(id)).forEach(spellRepository::deleteById);

        return new Catalog(List.copyOf(gs.getSpellTemplate()), saved);
    }

    /**
     * Le modèle de sort ne porte que du texte et des nombres : une image ou une liste
     * clé/valeur n'a pas de valeur simple à ranger dans un sort.
     */
    private static List<TemplateField> supported(List<TemplateField> template) {
        List<TemplateField> fields = template == null ? List.of() : template;
        for (TemplateField field : fields) {
            if (field != null && field.getType() != null
                    && field.getType() != FieldType.TEXT && field.getType() != FieldType.NUMBER) {
                throw new IllegalArgumentException(
                        "Un champ de sort est du texte ou un nombre : « " + field.getName() + " » ne l'est pas.");
            }
        }
        return fields;
    }

    /**
     * Valeurs non vides, telles qu'envoyées. Une valeur dont le champ a quitté le modèle est
     * gardée : modifier le modèle ne détruit jamais ce qui a été saisi.
     */
    private static Map<String, String> cleanValues(Map<String, String> values) {
        Map<String, String> out = new LinkedHashMap<>();
        if (values == null) return out;
        values.forEach((key, value) -> {
            if (!isBlank(key) && !isBlank(value)) out.put(key.strip(), value.strip());
        });
        return out;
    }

    private GameSystem system(String gameSystemId) {
        return gameSystemRepository.findById(gameSystemId)
                .orElseThrow(() -> new IllegalArgumentException("Système de jeu inconnu : " + gameSystemId));
    }

    private static String label(String value) {
        if (isBlank(value)) return null;
        String trimmed = value.strip();
        return trimmed.length() > MAX_LABEL_CHARS ? trimmed.substring(0, MAX_LABEL_CHARS) : trimmed;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
