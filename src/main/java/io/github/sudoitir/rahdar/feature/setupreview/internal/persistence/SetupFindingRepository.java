package io.github.sudoitir.rahdar.feature.setupreview.internal.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface SetupFindingRepository extends JpaRepository<SetupFindingEntity, FindingKey> {

    List<SetupFindingEntity> findByClusterId(UUID clusterId);

    /** The row, locked until the transaction ends, so of two changes at once the later sees what the earlier wrote. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<SetupFindingEntity> findWithLockByClusterIdAndCodeAndSubject(UUID clusterId, String code, String subject);
}
