package com.loremind.domain.campaigncontext.structure;

import lombok.Builder;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/**
 * Entité de domaine représentant un Chapter.
 * Subdivision d'un Arc (ex: "Chapitre 1: Le début").
 * Entité pure du domaine, sans dépendance technique.
 */
@Data
@Builder
public class Chapter {

    private String id;
    private String name;
    private String description;       // = Synopsis du chapitre dans l'UI
    private String arcId;              // Référence vers l'Arc parent
    private int order;                 // Ordre du chapitre dans l'arc

    /** Cle d'icone choisie par l'utilisateur (cf. CAMPAIGN_ICON_OPTIONS cote front). */
    private String icon;

    // Champs narratifs enrichis (voir docs/maquettes/campagne/détail/)
    private String gmNotes;            // Notes privées du MJ (non exportées vers FoundryVTT)
    private String playerObjectives;   // Objectifs des joueurs dans ce chapitre
    private String narrativeStakes;    // Enjeux narratifs dramatiques

    /**
     * Méthode guidée suivie par ce chapitre (« five-room », « investigation »…), ou {@code null}.
     * Identifiant opaque pour le Core : les méthodes sont décrites côté front. Posée par
     * l'assistant ou par {@code ChapterService.setGuidedMethod} ; une mise à jour ordinaire
     * du chapitre ne la touche pas.
     */
    private String guidedMethod;

    /**
     * IDs des pages du Lore associées à ce chapitre (weak cross-context references).
     * Permet au MJ de lier des PNJ / lieux / éléments du Lore qui apparaissent dans ce chapitre.
     */
    @Builder.Default
    private List<String> relatedPageIds = new ArrayList<>();

    /**
     * IDs des images (Shared Kernel) illustrant ce chapitre (ambiance).
     */
    @Builder.Default
    private List<String> illustrationImageIds = new ArrayList<>();

    /**
     * Placement voulu dans le livret PDF pour certaines de ces illustrations : id d'image →
     * nom d'un {@code ImagePlacement}. Une image absente de la carte suit les règles par défaut.
     */
    @Builder.Default
    private Map<String, String> illustrationPlacements = new HashMap<>();

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
