package io.github.sudoitir.rahdar.feature.messages.internal.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code dead_letter_rule} access (ADR-0011). */
public interface DeadLetterRuleRepository extends JpaRepository<DeadLetterRuleEntity, UUID> {

    List<DeadLetterRuleEntity> findByClusterIdOrderByCreatedAtAsc(UUID clusterId);
}
