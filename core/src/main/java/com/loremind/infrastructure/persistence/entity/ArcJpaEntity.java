package com.loremind.infrastructure.persistence.entity;

import com.loremind.domain.campaigncontext.structure.ArcType;
import com.loremind.infrastructure.persistence.converter.StringListJsonConverter;
import com.loremind.infrastructure.persistence.converter.StringMapJsonConverter;
import jakarta.persistence.*;
import org.hibernate.annotations.ColumnDefault;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/**
 * Entité JPA pour la persistance des Arcs en base de données PostgreSQL.
 */
@Entity
@Table(name = "arcs")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ArcJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "campaign_id", nullable = false)
    private Long campaignId;

    @Column(name = "\"order\"", nullable = false)
    private int order;

    /**
     * Type structurel de l'arc (LINEAR par défaut).
     * Stocké en STRING pour rester lisible en DB et résistant aux refactos d'ordre.
     */
    // length + @ColumnDefault (PAS columnDefinition brut) : Hibernate 6.6 recopie
    // columnDefinition tel quel dans son ALTER ... SET DATA TYPE de migration, et
    // PostgreSQL refuse DEFAULT à cet endroit (erreur à chaque démarrage).
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ColumnDefault("'LINEAR'")
    @Builder.Default
    private ArcType type = ArcType.LINEAR;

    @Column
    private String icon;

    // Champs narratifs enrichis — ajoutés automatiquement par Hibernate DDL (ddl-auto=update)
    @Column(columnDefinition = "TEXT")
    private String themes;

    @Column(columnDefinition = "TEXT")
    private String stakes;

    @Column(name = "gm_notes", columnDefinition = "TEXT")
    private String gmNotes;

    @Column(columnDefinition = "TEXT")
    private String rewards;

    @Column(columnDefinition = "TEXT")
    private String resolution;

    @Column(name = "hidden_truth", columnDefinition = "TEXT")
    private String hiddenTruth;

    @Column(name = "hooks", columnDefinition = "TEXT")
    private String hooks;

    /**
     * IDs des pages du Lore liées à cet arc, stockés en JSON dans une colonne TEXT.
     * Pas de FK cross-context : respect des Bounded Contexts.
     */
    @Column(name = "related_page_ids", columnDefinition = "TEXT")
    @Convert(converter = StringListJsonConverter.class)
    @Builder.Default
    private List<String> relatedPageIds = new ArrayList<>();

    /** IDs des images (Shared Kernel) illustrant cet arc. JSON dans colonne TEXT. */
    @Column(name = "illustration_image_ids", columnDefinition = "TEXT")
    @Convert(converter = StringListJsonConverter.class)
    @Builder.Default
    private List<String> illustrationImageIds = new ArrayList<>();

    /** Placement de certaines illustrations dans le livret PDF (id d'image → placement). JSON dans colonne TEXT. */
    @Column(name = "illustration_placements", columnDefinition = "TEXT")
    @Convert(converter = StringMapJsonConverter.class)
    @Builder.Default
    private Map<String, String> illustrationPlacements = new HashMap<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now(ZoneId.systemDefault());
        updatedAt = LocalDateTime.now(ZoneId.systemDefault());
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now(ZoneId.systemDefault());
    }
}
