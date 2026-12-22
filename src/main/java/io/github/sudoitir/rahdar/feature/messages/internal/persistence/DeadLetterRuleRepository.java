package io.github.sudoitir.rahdar.feature.messages.internal.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

/** {@code dead_letter_rule} access (ADR-0011). */
public interface DeadLetterRuleRepository extends JpaRepository<DeadLetterRuleEntity, UUID> {

    List<DeadLetterRuleEntity> findByClusterIdOrderByCreatedAtAsc(UUID clusterId);

    /** The row, locked until the transaction ends, so of two changes at once the later sees what the earlier wrote. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<DeadLetterRuleEntity> findWithLockById(UUID id);
}
