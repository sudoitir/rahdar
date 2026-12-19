package io.github.sudoitir.rahdar.feature.sql.internal.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SavedQueryRepository extends JpaRepository<SavedQuery, UUID> {

    /** The caller's own searches and everyone's shared ones. */
    @Query("select s from SavedQuery s where s.ownerId = :userId or s.visibility = 'SHARED'")
    List<SavedQuery> visibleTo(@Param("userId") UUID userId);

    long countByOwnerId(UUID ownerId);

    @Query("select count(s) > 0 from SavedQuery s where s.ownerId = :ownerId and lower(s.name) = lower(:name)"
            + " and (:excluding is null or s.id <> :excluding)")
    boolean nameTaken(@Param("ownerId") UUID ownerId, @Param("name") String name, @Param("excluding") UUID excluding);

    /** An owner's display name, for the list. */
    interface OwnerName {
        UUID getId();

        String getUsername();
    }

    @Query(value = "select id, username from app_user where id in (:ids)", nativeQuery = true)
    List<OwnerName> ownerNames(@Param("ids") Collection<UUID> ids);
}
