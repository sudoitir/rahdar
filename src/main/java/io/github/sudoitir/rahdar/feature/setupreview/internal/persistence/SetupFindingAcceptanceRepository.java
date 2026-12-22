package io.github.sudoitir.rahdar.feature.setupreview.internal.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface SetupFindingAcceptanceRepository extends JpaRepository<SetupFindingAcceptanceEntity, FindingKey> {

    List<SetupFindingAcceptanceEntity> findByClusterId(UUID clusterId);

    /** The row, locked until the transaction ends, so of two changes at once the later sees what the earlier wrote. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<SetupFindingAcceptanceEntity> findWithLockByClusterIdAndCodeAndSubject(
            UUID clusterId, String code, String subject);
}
