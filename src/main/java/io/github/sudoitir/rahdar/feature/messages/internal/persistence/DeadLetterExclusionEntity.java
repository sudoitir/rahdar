package io.github.sudoitir.rahdar.feature.messages.internal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A topic an operator keeps out of a cluster's dead-letter list (ADR-0273). */
@Entity
@Table(name = "dead_letter_exclusion")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class DeadLetterExclusionEntity {

    /** The key: the cluster and the topic's canonical id. */
    @Embeddable
    public record Key(
            @Column(name = "cluster_id", nullable = false) UUID clusterId,
            @Column(name = "topic", nullable = false) String topic)
            implements Serializable {}

    @EmbeddedId
    @EqualsAndHashCode.Include
    private Key key;

    @Column(name = "created_by", nullable = false, updatable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public DeadLetterExclusionEntity(UUID clusterId, String topic, String createdBy) {
        this.key = new Key(clusterId, topic);
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public UUID getClusterId() {
        return key.clusterId();
    }

    public String getTopic() {
        return key.topic();
    }
}
