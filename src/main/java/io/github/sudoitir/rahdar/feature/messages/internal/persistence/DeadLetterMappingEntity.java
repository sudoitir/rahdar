package io.github.sudoitir.rahdar.feature.messages.internal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/** An operator's statement that a dead-letter topic collects the dead letters of these topics (ADR-0242). */
@Entity
@Table(name = "dead_letter_mapping")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class DeadLetterMappingEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    @EqualsAndHashCode.Include
    private UUID id;

    @Column(name = "cluster_id", nullable = false, updatable = false)
    private UUID clusterId;

    @Column(name = "dead_letter", nullable = false, updatable = false)
    private String deadLetter;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "origins", nullable = false)
    private List<String> origins = new ArrayList<>();

    /** The offset each partition (as text) was re-driven up to by a run over a whole range. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "redriven_through", nullable = false)
    private Map<String, Long> redrivenThrough = new HashMap<>();

    @Column(name = "created_by", nullable = false, updatable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public DeadLetterMappingEntity(UUID clusterId, String deadLetter, List<String> origins, String createdBy) {
        this.clusterId = clusterId;
        this.deadLetter = deadLetter;
        this.origins = new ArrayList<>(origins);
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void origins(List<String> origins) {
        this.origins = new ArrayList<>(origins);
    }

    /** Raises the partition's mark to {@code offset}; a lower offset leaves it where it is. */
    public void redrivenThrough(int partition, long offset) {
        redrivenThrough.merge(String.valueOf(partition), offset, Math::max);
    }
}
