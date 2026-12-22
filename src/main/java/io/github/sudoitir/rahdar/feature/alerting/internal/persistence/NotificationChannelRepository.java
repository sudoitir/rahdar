package io.github.sudoitir.rahdar.feature.alerting.internal.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationChannelRepository extends JpaRepository<NotificationChannelEntity, UUID> {

    List<NotificationChannelEntity> findAllByOrderByName();

    Optional<NotificationChannelEntity> findByName(String name);

    /**
     * Locks the channel for its deletion, against a rule being bound to it too: {@link #findWithLockById} takes the
     * weaker lock that a new reference to the row does not wait for.
     */
    @Query(value = "SELECT id FROM notification_channel WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<UUID> lockForDelete(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<NotificationChannelEntity> findWithLockById(UUID id);
}
