package io.github.sudoitir.rahdar.kernel.security;

import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What identifies an account as one person, for telling two accounts apart: when it was created, its
 * email and the external identities it is linked to. Read as it stands now.
 */
@Component
@RequiredArgsConstructor
public class UserIdentityFacts {

    private final AppUserRepository users;

    /** One external identity: the provider and the subject it knows the person by. */
    public record Identity(String providerId, String externalSubject) {}

    /**
     * @param email as stored, null when the account has none; compare it ignoring case
     * @param identities empty for a local account
     * @param createdBy who created a service account; null for a person's
     */
    public record Facts(
            UUID userId, Instant createdAt, String email, Set<Identity> identities, boolean enabled, UUID createdBy) {}

    /** The service accounts the user created. */
    @Transactional(readOnly = true)
    public Set<UUID> createdBy(UUID userId) {
        return users.findByCreatedBy(userId).stream().map(AppUserEntity::getId).collect(Collectors.toSet());
    }

    /** The usernames of these accounts, sorted. One that is gone is left out. */
    @Transactional(readOnly = true)
    public List<String> usernames(Collection<UUID> userIds) {
        return users.findAllById(userIds).stream()
                .map(AppUserEntity::getUsername)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<Facts> of(UUID userId) {
        return users.findById(userId)
                .map(user -> new Facts(
                        user.getId(),
                        user.getCreatedAt(),
                        user.getEmail(),
                        user.getExternalSubject() == null
                                ? Set.of()
                                : Set.of(new Identity(user.getProviderId(), user.getExternalSubject())),
                        !user.isDisabled(),
                        user.getCreatedBy()));
    }
}
