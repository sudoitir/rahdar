package io.github.sudoitir.rahdar.feature.messages.internal.persistence;

import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionEntity.Key;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** {@code dead_letter_exclusion} access (ADR-0011). */
public interface DeadLetterExclusionRepository extends JpaRepository<DeadLetterExclusionEntity, Key> {

    @Query("select e from DeadLetterExclusionEntity e where e.key.clusterId = :clusterId order by e.key.topic")
    List<DeadLetterExclusionEntity> findByCluster(UUID clusterId);

    @Query("select count(e) from DeadLetterExclusionEntity e where e.key.clusterId = :clusterId")
    long countByCluster(UUID clusterId);
}
