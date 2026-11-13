package com.loremind.infrastructure.persistence.entity;

import com.loremind.infrastructure.persistence.converter.StringMapJsonConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

/**
 * Entité JPA d'un sort du catalogue d'un système de jeu (table {@code spells}, V32).
 * La suppression d'un système supprime ses sorts (clé étrangère en cascade).
 */
@Entity
@Table(name = "spells", indexes = {
        @Index(name = "ix_spells_game_system", columnList = "game_system_id")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SpellJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "game_system_id", nullable = false)
    private Long gameSystemId;

    @Column(nullable = false)
    private String name;

    @Column(name = "level")
    private String level;

    @Column(name = "school")
    private String school;

    @Column(columnDefinition = "TEXT")
    private String description;

    /** Valeurs des champs du modèle de sort, en JSON. */
    @Convert(converter = StringMapJsonConverter.class)
    @Column(name = "field_values", columnDefinition = "TEXT")
    private Map<String, String> values;

    @Column(name = "\"order\"", nullable = false)
    private int order;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now(ZoneId.systemDefault());
        updatedAt = createdAt;
        if (values == null) values = new HashMap<>();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now(ZoneId.systemDefault());
    }
}
