package io.github.sudoitir.rahdar.feature.messages.internal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UuidGenerator;

/**
 * A cluster's naming rule for dead-letter topics (ADR-0273): a custom rule has a pattern, and a row with a built-in's
 * key records that an operator switched that built-in. A built-in with no row is on.
 */
@Entity
@Table(name = "dead_letter_rule")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class DeadLetterRuleEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    @EqualsAndHashCode.Include
    private UUID id;

    @Column(name = "cluster_id", nullable = false, updatable = false)
    private UUID clusterId;

    @Column(name = "pattern", updatable = false)
    private String pattern;

    @Column(name = "builtin_key", updatable = false)
    private String builtinKey;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "created_by", nullable = false, updatable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    private DeadLetterRuleEntity(UUID clusterId, String pattern, String builtinKey, boolean enabled, String createdBy) {
        this.clusterId = clusterId;
        this.pattern = pattern;
        this.builtinKey = builtinKey;
        this.enabled = enabled;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    /** An operator's own rule, on. */
    public static DeadLetterRuleEntity custom(UUID clusterId, String pattern, String createdBy) {
        return new DeadLetterRuleEntity(clusterId, pattern, null, true, createdBy);
    }

    /** The switch an operator set on a built-in rule. */
    public static DeadLetterRuleEntity override(UUID clusterId, String builtinKey, boolean enabled, String createdBy) {
        return new DeadLetterRuleEntity(clusterId, null, builtinKey, enabled, createdBy);
    }

    public void enabled(boolean enabled) {
        this.enabled = enabled;
        this.updatedAt = Instant.now();
    }

    public boolean builtin() {
        return builtinKey != null;
    }
}
