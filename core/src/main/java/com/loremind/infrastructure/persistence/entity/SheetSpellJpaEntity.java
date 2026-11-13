package com.loremind.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Un sort connu d'une fiche (table {@code sheet_spells}, V33) : lien entre une fiche (PJ, PNJ
 * ou ennemi, désignée par son type et son identifiant) et un sort du catalogue du système.
 */
@Entity
@Table(name = "sheet_spells",
        indexes = @Index(name = "ix_sheet_spells_owner", columnList = "owner_type, owner_id"),
        uniqueConstraints = @UniqueConstraint(name = "uk_sheet_spells_owner_spell",
                columnNames = {"owner_type", "owner_id", "spell_id"}))
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SheetSpellJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code character}, {@code npc} ou {@code enemy}. */
    @Column(name = "owner_type", nullable = false, length = 16)
    private String ownerType;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "spell_id", nullable = false)
    private Long spellId;

    @Column(name = "\"order\"", nullable = false)
    private int order;
}
