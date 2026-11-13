package com.loremind.infrastructure.web.dto.campaigncontext;

import lombok.Data;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/**
 * DTO pour l'entité Chapter.
 * Objet de transfert de données pour l'API REST.
 */
@Data
public class ChapterDTO {

    private String id;
    private String name;
    private String description;
    private String arcId;
    private int order;

    /** Cle d'icone (cf. CAMPAIGN_ICON_OPTIONS cote front). */
    private String icon;

    // Champs narratifs enrichis
    private String gmNotes;
    private String playerObjectives;
    private String narrativeStakes;

    /**
     * Méthode guidée suivie (lecture seule ici : se change par
     * {@code PUT /api/chapters/{id}/guided-method}).
     */
    private String guidedMethod;

    /** IDs des pages du Lore liées (weak cross-context references). */
    private List<String> relatedPageIds = new ArrayList<>();

    /** IDs des images (Shared Kernel) illustrant ce chapitre (ambiance). */
    private List<String> illustrationImageIds = new ArrayList<>();

    /** Placement de certaines illustrations dans le livret PDF : id d'image → placement (absent = automatique). */
    private Map<String, String> illustrationPlacements = new HashMap<>();
}
