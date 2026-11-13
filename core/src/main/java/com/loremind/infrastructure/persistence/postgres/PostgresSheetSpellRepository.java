package com.loremind.infrastructure.persistence.postgres;

import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.SheetSpellRepository;
import com.loremind.infrastructure.persistence.entity.SheetSpellJpaEntity;
import com.loremind.infrastructure.persistence.jpa.SheetSpellJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * Adaptateur JPA des sorts connus d'une fiche.
 */
@Repository
public class PostgresSheetSpellRepository implements SheetSpellRepository {

    private final SheetSpellJpaRepository jpaRepository;

    public PostgresSheetSpellRepository(SheetSpellJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public List<String> findSpellIds(SheetKind kind, String ownerId) {
        return jpaRepository.findByOwnerTypeAndOwnerIdOrderByOrderAsc(kind.wireName(), Long.parseLong(ownerId)).stream()
                .map(link -> link.getSpellId().toString())
                .toList();
    }

    @Override
    @Transactional
    public void replace(SheetKind kind, String ownerId, List<String> spellIds) {
        Long owner = Long.parseLong(ownerId);
        jpaRepository.deleteByOwner(kind.wireName(), owner);
        List<SheetSpellJpaEntity> links = new ArrayList<>();
        for (int i = 0; i < spellIds.size(); i++) {
            links.add(SheetSpellJpaEntity.builder()
                    .ownerType(kind.wireName()).ownerId(owner)
                    .spellId(Long.parseLong(spellIds.get(i))).order(i)
                    .build());
        }
        jpaRepository.saveAll(links);
    }
}
