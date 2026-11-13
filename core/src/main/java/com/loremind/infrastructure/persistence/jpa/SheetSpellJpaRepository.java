package com.loremind.infrastructure.persistence.jpa;

import com.loremind.infrastructure.persistence.entity.SheetSpellJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SheetSpellJpaRepository extends JpaRepository<SheetSpellJpaEntity, Long> {

    List<SheetSpellJpaEntity> findByOwnerTypeAndOwnerIdOrderByOrderAsc(String ownerType, Long ownerId);

    /** Suppression directe en base : les liens suivants peuvent être réinsérés dans la même transaction. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from SheetSpellJpaEntity l where l.ownerType = :ownerType and l.ownerId = :ownerId")
    void deleteByOwner(@Param("ownerType") String ownerType, @Param("ownerId") Long ownerId);
}
