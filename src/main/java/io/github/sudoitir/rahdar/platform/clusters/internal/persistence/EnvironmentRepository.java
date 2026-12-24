package io.github.sudoitir.rahdar.platform.clusters.internal.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EnvironmentRepository extends JpaRepository<EnvironmentEntity, UUID> {

    List<EnvironmentEntity> findAllByOrderBySortOrderAscNameAsc();

    boolean existsByName(String name);

    Optional<EnvironmentEntity> findByName(String name);

    /** Locks the environment for a change or its deletion, against a cluster being moved to it at the same moment. */
    @Query(value = "SELECT id FROM environment WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<UUID> lock(@Param("id") UUID id);
}
