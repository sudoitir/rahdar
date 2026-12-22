package io.github.sudoitir.rahdar.feature.alerting.internal.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** What the channel screen shows of {@code alert_delivery} (ADR-0105 D6); sending is {@link AlertDeliveryQueue}. */
public interface AlertDeliveryRepository extends JpaRepository<AlertDeliveryEntity, Long> {

    /** How many notices {@code source} queued since {@code since}; served by {@code ix_alert_delivery_source_created}. */
    long countBySourceAndCreatedAtGreaterThanEqual(String source, Instant since);

    /** A channel's delivery log, newest first. Served by {@code ix_alert_delivery_channel_seq}. */
    Page<AlertDeliveryEntity> findByChannelIdOrderBySeqDesc(UUID channelId, Pageable page);

    /** Each channel's newest delivery, one index probe per channel rather than a scan of the ledger. */
    @Query(
            value = "SELECT d.* FROM notification_channel c CROSS JOIN LATERAL ("
                    + "SELECT * FROM alert_delivery d WHERE d.channel_id = c.id ORDER BY d.seq DESC LIMIT 1) d",
            nativeQuery = true)
    List<AlertDeliveryEntity> latestPerChannel();

    /** Waiting deliveries, and what succeeded and died since {@code since}, per channel. */
    @Query(
            value = "SELECT channel_id AS channelId,"
                    + " count(*) FILTER (WHERE state = 'PENDING') AS pending,"
                    + " count(*) FILTER (WHERE state = 'DEAD' AND created_at >= :since) AS failed,"
                    + " count(*) FILTER (WHERE state = 'SENT' AND created_at >= :since) AS sent"
                    + " FROM alert_delivery WHERE state = 'PENDING' OR created_at >= :since"
                    + " GROUP BY channel_id",
            nativeQuery = true)
    List<ChannelDeliveryCounts> countsSince(@Param("since") Instant since);

    interface ChannelDeliveryCounts {
        UUID getChannelId();

        long getPending();

        long getFailed();

        long getSent();
    }
}
