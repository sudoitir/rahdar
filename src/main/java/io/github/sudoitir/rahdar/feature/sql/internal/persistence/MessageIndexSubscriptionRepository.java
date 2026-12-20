package io.github.sudoitir.rahdar.feature.sql.internal.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface MessageIndexSubscriptionRepository extends JpaRepository<MessageIndexSubscriptionEntity, UUID> {

    List<MessageIndexSubscriptionEntity> findByClusterId(UUID clusterId);

    List<MessageIndexSubscriptionEntity> findByEnabledTrue();

    /** Records the offset of the last message a cluster-wide stream capture stored, in its own short transaction. */
    @Modifying
    @Transactional
    @Query("update MessageIndexSubscriptionEntity s set s.readOffset = :offset where s.id = :subscription")
    void saveReadOffset(@Param("subscription") UUID subscriptionId, @Param("offset") long offset);

    /** Forgets the offset once the log it counted in is gone: a re-created log starts again at zero. */
    @Modifying
    @Transactional
    @Query("update MessageIndexSubscriptionEntity s set s.readOffset = null where s.id = :subscription")
    void clearReadOffset(@Param("subscription") UUID subscriptionId);
}
