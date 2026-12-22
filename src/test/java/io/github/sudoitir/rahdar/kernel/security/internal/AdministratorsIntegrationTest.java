package io.github.sudoitir.rahdar.kernel.security.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.AdministrationAudit;
import io.github.sudoitir.rahdar.kernel.security.ExternalIdentity;
import io.github.sudoitir.rahdar.kernel.security.IdentityProvisioner;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.GrantRequest;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.EnvironmentViews.EnvironmentRequest;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.RowRace;
import java.util.List;
import java.util.Set;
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
import org.springframework.transaction.support.TransactionTemplate;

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

    @Autowired
    AccessChangeLock lock;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    EnvironmentService environments;

    @Autowired
    ClusterService clusterService;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    GroupMappingRepository mappings;

    @Autowired
    IdentityProvisioner provisioner;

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

    /**
     * Runs {@code change} against a transaction that holds the lock administrators' changes take first, and expects it
     * to wait there without holding the row {@code rowOf} names.
     */
    private void waitsBeforeItHolds(String rowOf, UUID id, Runnable change) {
        Throwable failed = RowRace.against(
                transactions,
                jdbc,
                lock::take,
                change,
                () -> assertThat(jdbc.queryForList(
                                "SELECT 1 FROM " + rowOf + " = ? FOR UPDATE SKIP LOCKED", Integer.class, id))
                        .as("the row is free while the change waits")
                        .hasSize(1));
        assertThat(failed).isNull();
    }

    @Test
    void deletingAnEnvironmentOrAClusterWaitsForAnAccessChangeBeforeItHoldsARow() {
        UUID environment = environments
                .create(new EnvironmentRequest("order-" + UUID.randomUUID(), null, 1))
                .id();
        UUID cluster = clusters.save(new ClusterEntity("artemis", "order-" + UUID.randomUUID(), null, null))
                .getId();

        waitsBeforeItHolds("environment WHERE id", environment, () -> environments.delete(environment));
        waitsBeforeItHolds("cluster WHERE id", cluster, () -> clusterService.delete(cluster));

        assertThat(clusters.existsById(cluster)).isFalse();
    }

    @Test
    void aSignInThatTakesAGrantAwayWaitsForAnAccessChangeBeforeItHoldsARow() {
        UUID viewer = roles.findByName("VIEWER").orElseThrow().getId();
        String provider = "order-" + UUID.randomUUID();
        String subject = "subject-" + UUID.randomUUID();
        GroupMappingEntity mapping =
                mappings.save(new GroupMappingEntity(provider, "eng", viewer, "GLOBAL", ScopeIds.GLOBAL));
        provisioner.provision(new ExternalIdentity(provider, subject, subject, null, Set.of("eng")));
        UUID userId = users.findByProviderIdAndExternalSubject(provider, subject)
                .orElseThrow()
                .getId();

        waitsBeforeItHolds(
                "user_group WHERE user_id",
                userId,
                () -> provisioner.provision(new ExternalIdentity(provider, subject, subject, null, Set.of())));

        assertThat(userRoles.findByIdUserId(userId)).isEmpty();
        mappings.delete(mapping);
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
