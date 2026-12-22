package io.github.sudoitir.rahdar.feature.alerting.internal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

/**
 * Maps {@code alert_firing} (changeset 013): the append-only start/resolve
 * history {@code alert_state} alone cannot hold, since that row is overwritten
 * in place on every transition (ADR-0035).
 */
@Entity
// Only what changed is written: an alert that ends must not undo an acknowledgement made while it was being judged.
@DynamicUpdate
@Table(name = "alert_firing")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class AlertFiringEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "seq", nullable = false, updatable = false)
    @EqualsAndHashCode.Include
    private Long seq;

    @Column(name = "cluster_id", updatable = false)
    private UUID clusterId;

    @Column(name = "rule_id", nullable = false, updatable = false)
    private UUID ruleId;

    @Column(name = "subject_key", nullable = false, updatable = false)
    private String subjectKey;

    @Column(name = "severity", nullable = false, updatable = false)
    private String severity;

    @Column(name = "value")
    private Double value;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    @Column(name = "acknowledged_by")
    private String acknowledgedBy;

    /** The rule's name, for when the rule is gone; null for one that fired before it was kept. */
    @Column(name = "rule_name")
    private String ruleName;

    /** Why it ended without its condition ending, or null: {@code RULE_DISABLED} or {@code RULE_DELETED}. */
    @Column(name = "closed_because")
    private String closedBecause;

    public AlertFiringEntity(
            UUID clusterId, UUID ruleId, String subjectKey, String severity, Double value, Instant startedAt) {
        this.clusterId = clusterId;
        this.ruleId = ruleId;
        this.subjectKey = subjectKey;
        this.severity = severity;
        this.value = value;
        this.startedAt = startedAt;
    }

    /** Since when it is not sent because of maintenance; null once it was sent, or when it never was held. */
    @Column(name = "held_since")
    private Instant heldSince;

    public void close(Instant at, String because) {
        this.resolvedAt = at;
        this.closedBecause = because;
    }

    public void resolve(Instant resolvedAt) {
        this.resolvedAt = resolvedAt;
    }
}
