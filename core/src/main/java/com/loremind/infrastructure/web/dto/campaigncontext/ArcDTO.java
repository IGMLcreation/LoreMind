package com.loremind.infrastructure.web.dto.campaigncontext;

import lombok.Data;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/**
 * DTO pour l'entité Arc.
 * Objet de transfert de données pour l'API REST.
 */
@Data
public class ArcDTO {

    private String id;
    private String name;
    private String description;
    private String campaignId;
    private int order;

    /** Type structurel : "LINEAR" (défaut) | "HUB". Sérialisé comme String pour faciliter le front. */
    private String type;

    /** Cle d'icone (cf. CAMPAIGN_ICON_OPTIONS cote front). */
    private String icon;

    // Champs narratifs enrichis
    private String themes;
    private String stakes;
    private String gmNotes;
    private String rewards;
    private String resolution;
    private String hiddenTruth;
    private String hooks;

    /** IDs des pages du Lore liées à cet arc (weak cross-context references). */
    private List<String> relatedPageIds = new ArrayList<>();

    /** IDs des images (Shared Kernel) illustrant cet arc (ambiance). */
    private List<String> illustrationImageIds = new ArrayList<>();

    /** Placement de certaines illustrations dans le livret PDF : id d'image → placement (absent = automatique). */
    private Map<String, String> illustrationPlacements = new HashMap<>();
}
