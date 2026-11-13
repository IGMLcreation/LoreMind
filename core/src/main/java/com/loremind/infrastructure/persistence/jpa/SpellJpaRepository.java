package com.loremind.infrastructure.persistence.jpa;

import com.loremind.infrastructure.persistence.entity.SpellJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SpellJpaRepository extends JpaRepository<SpellJpaEntity, Long> {

    List<SpellJpaEntity> findByGameSystemIdOrderByOrderAsc(Long gameSystemId);
}
