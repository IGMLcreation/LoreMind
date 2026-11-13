package com.loremind.infrastructure.persistence.entity;

import com.loremind.domain.shared.template.TemplateField;
import com.loremind.infrastructure.persistence.converter.TemplateFieldListJsonConverter;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Entité JPA pour la persistance des GameSystems (systèmes de JDR).
 */
@Entity
@Table(name = "game_systems")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GameSystemJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "rules_markdown", columnDefinition = "TEXT")
    private String rulesMarkdown;

    @Column(name = "rules_markdown_en", columnDefinition = "TEXT")
    private String rulesMarkdownEn;

    /** Template PJ serialise en JSON via {@link TemplateFieldListJsonConverter}. */
    @Convert(converter = TemplateFieldListJsonConverter.class)
    @Column(name = "character_template", columnDefinition = "TEXT")
    private List<TemplateField> characterTemplate;

    /** Template PNJ serialise en JSON. */
    @Convert(converter = TemplateFieldListJsonConverter.class)
    @Column(name = "npc_template", columnDefinition = "TEXT")
    private List<TemplateField> npcTemplate;

    /** Template ENNEMI (bestiaire) serialise en JSON. */
    @Convert(converter = TemplateFieldListJsonConverter.class)
    @Column(name = "enemy_template", columnDefinition = "TEXT")
    private List<TemplateField> enemyTemplate;

    /** Modèle de sort (champs propres au système de chaque sort du catalogue), en JSON. Nullable. */
    @Convert(converter = TemplateFieldListJsonConverter.class)
    @Column(name = "spell_template", columnDefinition = "TEXT")
    private List<TemplateField> spellTemplate;

    /** Type d'acteur Foundry pour les ennemis maison (import de structure). Nullable. */
    @Column(name = "foundry_actor_type")
    private String foundryActorType;

    @Column
    private String author;

    @Column(name = "is_public", nullable = false)
    private boolean isPublic;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now(ZoneId.systemDefault());
        updatedAt = createdAt;
        if (characterTemplate == null) characterTemplate = new ArrayList<>();
        if (npcTemplate == null) npcTemplate = new ArrayList<>();
        if (enemyTemplate == null) enemyTemplate = new ArrayList<>();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now(ZoneId.systemDefault());
    }
}
