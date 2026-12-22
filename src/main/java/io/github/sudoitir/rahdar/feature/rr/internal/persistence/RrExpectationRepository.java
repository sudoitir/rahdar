package io.github.sudoitir.rahdar.feature.rr.internal.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface RrExpectationRepository extends JpaRepository<RrExpectationEntity, UUID> {

    List<RrExpectationEntity> findByClusterIdOrderByRequestDestination(UUID clusterId);

    List<RrExpectationEntity> findByEnabledTrue();

    boolean existsByClusterIdAndRequestDestination(UUID clusterId, String requestDestination);

    /** The row, locked until the transaction ends, so of two changes at once the later sees what the earlier wrote. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RrExpectationEntity> findWithLockById(UUID id);
}
