package io.github.sudoitir.rahdar.feature.apitokens.internal.persistence;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ApiTokenRepository extends JpaRepository<ApiTokenEntity, UUID> {

    Optional<ApiTokenEntity> findByPrefix(String prefix);

    Optional<ApiTokenEntity> findByPreviousPrefix(String previousPrefix);

    List<ApiTokenEntity> findAllByOrderByCreatedAtDesc();

    List<ApiTokenEntity> findByUserIdOrderByCreatedAtDesc(UUID userId);

    @Query(
            value = "SELECT DISTINCT user_id FROM api_token WHERE :person = ANY (shown_to) AND user_id <> :person",
            nativeQuery = true)
    Set<UUID> findOwnersOfTokensShownTo(UUID person);
}
