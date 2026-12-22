package io.github.sudoitir.rahdar.kernel.security.internal.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RoleRepository extends JpaRepository<RoleEntity, UUID> {

    Optional<RoleEntity> findByName(String name);

    List<RoleEntity> findAllByOrderByName();

    /** Locks the role for its deletion, against being granted at the same moment. */
    @Query(value = "SELECT id FROM role WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<UUID> lockForDelete(@Param("id") UUID id);
}
