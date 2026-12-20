package io.github.sudoitir.rahdar.feature.sql.internal.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface MessageCaptureNodeRepository
        extends JpaRepository<MessageCaptureNodeEntity, MessageCaptureNodeEntity.Key> {

    List<MessageCaptureNodeEntity> findBySubscriptionId(UUID subscriptionId);

    Optional<MessageCaptureNodeEntity> findBySubscriptionIdAndNodeId(UUID subscriptionId, UUID nodeId);

    void deleteBySubscriptionIdAndNodeId(UUID subscriptionId, UUID nodeId);

    /** Records the offset of the last message a stream capture stored, in its own short transaction. */
    @Modifying
    @Transactional
    @Query("update MessageCaptureNodeEntity n set n.readOffset = :offset"
            + " where n.subscriptionId = :subscription and n.nodeId = :node")
    void saveReadOffset(
            @Param("subscription") UUID subscriptionId, @Param("node") UUID nodeId, @Param("offset") long offset);
}
