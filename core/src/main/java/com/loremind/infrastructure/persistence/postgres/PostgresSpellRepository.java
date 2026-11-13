package com.loremind.infrastructure.persistence.postgres;

import com.loremind.domain.gamesystemcontext.Spell;
import com.loremind.domain.gamesystemcontext.ports.SpellRepository;
import com.loremind.infrastructure.persistence.entity.SpellJpaEntity;
import com.loremind.infrastructure.persistence.jpa.SpellJpaRepository;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.List;

/**
 * Adaptateur JPA du catalogue de sorts.
 */
@Repository
public class PostgresSpellRepository implements SpellRepository {

    private final SpellJpaRepository jpaRepository;

    public PostgresSpellRepository(SpellJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public Spell save(Spell spell) {
        return toDomainEntity(jpaRepository.save(toJpaEntity(spell)));
    }

    @Override
    public List<Spell> findByGameSystemId(String gameSystemId) {
        return jpaRepository.findByGameSystemIdOrderByOrderAsc(Long.parseLong(gameSystemId)).stream()
                .map(this::toDomainEntity)
                .toList();
    }

    @Override
    public void deleteById(String id) {
        jpaRepository.deleteById(Long.parseLong(id));
    }

    @Override
    public List<String> existingIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return jpaRepository.findAllById(ids.stream().map(Long::parseLong).toList()).stream()
                .map(e -> e.getId().toString())
                .toList();
    }

    private Spell toDomainEntity(SpellJpaEntity e) {
        return Spell.builder()
                .id(e.getId().toString())
                .gameSystemId(e.getGameSystemId().toString())
                .name(e.getName())
                .level(e.getLevel())
                .school(e.getSchool())
                .description(e.getDescription())
                .values(e.getValues() != null ? new HashMap<>(e.getValues()) : new HashMap<>())
                .order(e.getOrder())
                .createdAt(e.getCreatedAt())
                .updatedAt(e.getUpdatedAt())
                .build();
    }

    private SpellJpaEntity toJpaEntity(Spell s) {
        return SpellJpaEntity.builder()
                .id(s.getId() != null ? Long.parseLong(s.getId()) : null)
                .gameSystemId(Long.parseLong(s.getGameSystemId()))
                .name(s.getName())
                .level(s.getLevel())
                .school(s.getSchool())
                .description(s.getDescription())
                .values(new HashMap<>(s.getValues()))
                .order(s.getOrder())
                .createdAt(s.getCreatedAt())
                .updatedAt(s.getUpdatedAt())
                .build();
    }
}
