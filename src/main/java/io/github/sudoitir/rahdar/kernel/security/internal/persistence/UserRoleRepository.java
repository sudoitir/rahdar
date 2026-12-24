package io.github.sudoitir.rahdar.kernel.security.internal.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRoleRepository extends JpaRepository<UserRoleEntity, UserRoleEntity.Key> {

    List<UserRoleEntity> findByIdUserId(UUID userId);

    List<UserRoleEntity> findByIdRoleId(UUID roleId);

    long countByIdRoleId(UUID roleId);

    /** Enabled people other than this one who hold ADMIN everywhere, whatever id the grant was stored under. */
    @Query(value = """
                    SELECT count(DISTINCT u.id) FROM user_role g
                    JOIN role r ON r.id = g.role_id
                    JOIN app_user u ON u.id = g.user_id
                    WHERE r.name = 'ADMIN' AND g.scope_type = 'GLOBAL' AND NOT u.disabled AND u.provider_id <> '#service'
                      AND u.id <> :userId""", nativeQuery = true)
    long countAdministratorsBeside(@Param("userId") UUID userId);

    void deleteByIdScopeTypeAndIdScopeId(String scopeType, UUID scopeId);
}
