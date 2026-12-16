package io.github.sudoitir.rahdar.system.activemq.internal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Maps the {@code activemq_connection} table: how an ActiveMQ Classic cluster is reached beyond its nodes. The nodes
 * and their URLs are the cluster's stored nodes.
 */
@Entity
@Table(name = "activemq_connection")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ActiveMqConnectionEntity {

    @Id
    @Column(name = "cluster_id", nullable = false, updatable = false)
    private UUID clusterId;

    @Column(name = "watch_interval_seconds", nullable = false)
    private int watchIntervalSeconds;

    public ActiveMqConnectionEntity(UUID clusterId, int watchIntervalSeconds) {
        this.clusterId = clusterId;
        change(watchIntervalSeconds);
    }

    public void change(int watchIntervalSeconds) {
        this.watchIntervalSeconds = watchIntervalSeconds;
    }
}
