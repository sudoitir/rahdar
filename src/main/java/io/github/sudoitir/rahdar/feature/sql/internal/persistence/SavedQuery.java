package io.github.sudoitir.rahdar.feature.sql.internal.persistence;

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
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

/** Maps {@code sql_saved_query}: a search an operator keeps by name, private or shared with everyone. */
@Entity
@Table(name = "sql_saved_query")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class SavedQuery {

    public enum Visibility {
        PRIVATE,
        SHARED
    }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    @EqualsAndHashCode.Include
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "query", nullable = false)
    private String query;

    @Column(name = "visibility", nullable = false)
    private String visibility;

    public SavedQuery(UUID ownerId, String name, String query, Visibility visibility, Instant now) {
        this.ownerId = ownerId;
        this.name = name;
        this.query = query;
        this.visibility = visibility.name();
        this.updatedAt = now;
    }

    public Visibility visibility() {
        return Visibility.valueOf(visibility);
    }
}
