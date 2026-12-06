package io.github.sudoitir.rahdar.feature.messages.internal.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code dead_letter_mapping} access (ADR-0011). */
public interface DeadLetterMappingRepository extends JpaRepository<DeadLetterMappingEntity, UUID> {

    List<DeadLetterMappingEntity> findByClusterIdOrderByDeadLetterAsc(UUID clusterId);

    Optional<DeadLetterMappingEntity> findByClusterIdAndDeadLetter(UUID clusterId, String deadLetter);
}
