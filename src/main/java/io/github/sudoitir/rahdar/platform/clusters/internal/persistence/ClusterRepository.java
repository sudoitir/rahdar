package io.github.sudoitir.rahdar.platform.clusters.internal.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code cluster} access (ADR-0011: JPA over the Liquibase-owned schema). */
public interface ClusterRepository extends JpaRepository<ClusterEntity, UUID> {

    List<ClusterEntity> findAllByOrderByNameAsc();

    List<ClusterEntity> findByNameAndSystem(String name, String system);

    /** Locks the cluster for a change of its own row, which its nodes and history do not wait for. */
    @Query(value = "SELECT id FROM cluster WHERE id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UUID> lock(@Param("id") UUID id);
}
