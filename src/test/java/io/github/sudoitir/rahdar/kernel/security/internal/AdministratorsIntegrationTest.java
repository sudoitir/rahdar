package io.github.sudoitir.rahdar.kernel.security.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.AdministrationAudit;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.GrantRequest;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** An installation always keeps an administrator, whatever two people do at once and however a grant was stored. */
@ExtendWith(AdminAuthenticationExtension.class)
class AdministratorsIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    UserService service;

    @Autowired
    AppUserRepository users;

    @Autowired
    RoleRepository roles;

    @Autowired
    UserRoleRepository userRoles;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoSpyBean
    AdministrationAudit audit;

    private UUID adminRole() {
        return roles.findByName("ADMIN").orElseThrow().getId();
    }

    private UUID user() {
        AppUserEntity user = AppUserEntity.local("admins-" + UUID.randomUUID(), null, "{noop}x");
        return users.save(user).getId();
    }

    private UUID administrator(UUID scopeId) {
        UUID userId = user();
        userRoles.save(new UserRoleEntity(userId, adminRole(), "GLOBAL", scopeId));
        return userId;
    }

    /** Runs {@code check} with no other account enabled, and enables them again. */
    private void alone(Runnable check) {
        List<UUID> others =
                jdbc.queryForList("UPDATE app_user SET disabled = true WHERE NOT disabled RETURNING id", UUID.class);
        try {
            check.run();
        } finally {
            others.forEach(id -> jdbc.update("UPDATE app_user SET disabled = false WHERE id = ?", id));
        }
    }

    private static CompletableFuture<Throwable> start(Runnable change) {
        CompletableFuture<Throwable> outcome = new CompletableFuture<>();
        Thread.ofVirtual().start(new DelegatingSecurityContextRunnable(() -> {
            try {
                change.run();
                outcome.complete(null);
            } catch (RuntimeException e) {
                outcome.complete(e);
            }
        }));
        return outcome;
    }

    @Test
    void twoAdministratorsDisabledAtOnceLeaveOne() {
        alone(() -> {
            UUID first = administrator(ScopeIds.GLOBAL);
            UUID second = administrator(ScopeIds.GLOBAL);
            // Both changes stop after their check, until the other one is there too or cannot get there.
            CyclicBarrier checked = new CyclicBarrier(2);
            doAnswer(call -> {
                        try {
                            checked.await(3, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            // The other one waits for this one to commit.
                        }
                        return call.callRealMethod();
                    })
                    .when(audit)
                    .changed(eq("USER_DISABLE"), any(), any(), any());

            List<CompletableFuture<Throwable>> outcomes =
                    List.of(start(() -> service.disable(first)), start(() -> service.disable(second)));

            List<Throwable> refused = outcomes.stream()
                    .map(outcome -> outcome.orTimeout(20, TimeUnit.SECONDS).join())
                    .filter(e -> e != null)
                    .toList();
            assertThat(refused).singleElement().isInstanceOf(ConflictException.class);
            assertThat(users.findAllById(List.of(first, second)))
                    .extracting(AppUserEntity::isDisabled)
                    .containsExactlyInAnyOrder(true, false);
        });
    }

    @Test
    void aGlobalGrantIsStoredUnderTheOneGlobalIdWhateverIdCameWithIt() {
        UUID userId = user();

        service.addGrant(userId, new GrantRequest(adminRole(), "GLOBAL", UUID.randomUUID()));

        assertThat(userRoles.findByIdUserId(userId))
                .extracting(UserRoleEntity::getScopeId)
                .containsExactly(ScopeIds.GLOBAL);
    }

    @Test
    void aGlobalGrantStoredUnderAnotherIdIsListedAndRevokedAsGlobal() {
        administrator(ScopeIds.GLOBAL);
        UUID userId = administrator(UUID.randomUUID());
        assertThat(service.list())
                .filteredOn(user -> user.id().equals(userId))
                .flatExtracting(user -> user.grants())
                .singleElement()
                .satisfies(grant -> assertThat(grant.scopeId()).isNull());

        service.removeGrant(userId, adminRole(), "GLOBAL", null);

        assertThat(userRoles.findByIdUserId(userId)).isEmpty();
    }
}
