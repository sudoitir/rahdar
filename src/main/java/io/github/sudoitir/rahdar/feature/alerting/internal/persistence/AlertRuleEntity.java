package io.github.sudoitir.rahdar.feature.alerting.internal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * Maps {@code alert_rule} (changesets 006, 013). Either a metric-threshold rule
 * ({@code metric}/{@code comparator}/{@code threshold} set) or a state-condition
 * rule ({@code stateCondition} set) — never both, enforced by
 * {@code ck_alert_rule_kind_shape} (ADR-0035).
 */
@Entity
@Table(name = "alert_rule")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class AlertRuleEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    @EqualsAndHashCode.Include
    private UUID id;

    @Column(name = "cluster_id", updatable = false)
    private UUID clusterId;

    @Column(name = "name", nullable = false)
    private String name = "";

    @Column(name = "kind", nullable = false)
    private String kind;

    @Column(name = "metric")
    private String metric;

    @Column(name = "comparator")
    private String comparator;

    @Column(name = "threshold")
    private Double threshold;

    @Column(name = "state_condition")
    private String stateCondition;

    @Column(name = "for_seconds", nullable = false)
    private int forSeconds;

    @Column(name = "severity", nullable = false)
    private String severity = "WARNING";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "scope")
    private String scope;

    /** Where the people it pages find what to do. */
    @Column(name = "runbook_url")
    private String runbookUrl;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** What a metric-threshold rule compares: {@code metric comparator threshold}. */
    public record Condition(String metric, String comparator, double threshold) {}

    public static AlertRuleEntity threshold(
            UUID clusterId, String name, Condition condition, int forSeconds, String severity, String scope) {
        AlertRuleEntity r = new AlertRuleEntity();
        r.clusterId = clusterId;
        r.name = name;
        r.kind = "METRIC_THRESHOLD";
        r.metric = condition.metric();
        r.comparator = condition.comparator();
        r.threshold = condition.threshold();
        r.forSeconds = forSeconds;
        r.severity = severity;
        r.scope = scope;
        return r;
    }

    public static AlertRuleEntity state(
            UUID clusterId, String name, String stateCondition, int forSeconds, String severity) {
        AlertRuleEntity r = new AlertRuleEntity();
        r.clusterId = clusterId;
        r.name = name;
        r.kind = "STATE";
        r.stateCondition = stateCondition;
        r.forSeconds = forSeconds;
        r.severity = severity;
        return r;
    }

    public boolean isThreshold() {
        return "METRIC_THRESHOLD".equals(kind);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
