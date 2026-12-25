package io.github.sudoitir.rahdar.kernel.audit;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService.Recent;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventEntity;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TeamAccessFixture;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** {@link AuditQueryService#recent}: one query across clusters, each cluster's part chosen by the page rule. */
@ExtendWith(AdminAuthenticationExtension.class)
class AuditQueryServiceTest extends PostgresIntegrationTest {

    @Autowired
    AuditQueryService queries;

    @Autowired
    AuditEventRepository audit;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    TeamService teamService;

    @Autowired
    RoleRepository roles;

    @Autowired
    AppUserRepository users;

    private UUID a;
    private UUID b;
    private Authentication admin;

    @BeforeEach
    void seed() {
        admin = SecurityContextHolder.getContext().getAuthentication();
        a = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "a-" + UUID.randomUUID(), null, null))
                .getId();
        b = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "b-" + UUID.randomUUID(), null, null))
                .getId();
        save(a, "PURGE_QUEUE", "SUBSCRIPTION", "orders.1", false);
        save(a, "PURGE_QUEUE", "SUBSCRIPTION", "other.1", false);
        save(b, "DELETE_QUEUE", "SUBSCRIPTION", "billing.1", false);
        save(b, "PURGE_QUEUE", "SUBSCRIPTION", "billing.2", true);
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.getContext().setAuthentication(admin);
        audit.deleteAll();
        clusters.deleteById(a);
        clusters.deleteById(b);
    }

    private void save(UUID cluster, String action, String type, String name, boolean dryRun) {
        AuditEventEntity e = new AuditEventEntity(
                action,
                new Actor("anonymous", null, "req", null),
                new AuditEventEntity.Target(type, name, cluster, "prod", null),
                null,
                dryRun);
        e.markSuccess(1);
        audit.save(e);
    }

    @Test
    void anAdministratorReadsTheNewestAcrossClustersWithoutPreviews() {
        Recent recent = queries.recent(List.of(a, b), 10);

        assertThat(recent.restricted()).isFalse();
        assertThat(recent.events()).hasSize(3);
        assertThat(recent.events()).extracting(e -> e.event().targetName()).doesNotContain("billing.2");
        assertThat(recent.events().getFirst().event().ts())
                .isAfterOrEqualTo(recent.events().getLast().event().ts());
        assertThat(recent.events())
                .extracting(AuditQueryService.RecentEvent::clusterId)
                .contains(a, b);
    }

    @Test
    void searchesAreNoChangesAndTakeNoPlaceOfOne() {
        for (String search : List.of("sql.query", "sql.query.cluster", "sql.sample", "sql.tail")) {
            save(a, search, "CLUSTER", "a", false);
        }
        save(a, "sql.index.create", "CLUSTER", "a", false);

        assertThat(queries.recent(List.of(a), 3).events())
                .extracting(e -> e.event().action())
                .containsExactlyInAnyOrder("sql.index.create", "PURGE_QUEUE", "PURGE_QUEUE");
    }

    @Test
    void theLimitCapsTheEvents() {
        assertThat(queries.recent(List.of(a, b), 2).events()).hasSize(2);
    }

    @Test
    void aReaderOfSomeQueuesReadsOnlyTheEventsAboutThem() {
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID member = fixture.member(fixture.team("orders", a, "orders.*"), "TEAM_VIEWER");
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));

        Recent recent = queries.recent(List.of(a, b), 10);

        assertThat(recent.restricted()).isFalse();
        assertThat(recent.events()).extracting(e -> e.event().targetName()).containsExactly("orders.1");
        assertThat(recent.events()).allSatisfy(e -> assertThat(e.clusterId()).isEqualTo(a));
    }

    @Test
    void aCallerWhoReadsNothingOfTheirClustersIsToldItIsRestrictedNotEmpty() {
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID member = fixture.member(fixture.team("unrelated", a, "nothing.*"), "TEAM_VIEWER");
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));

        Recent recent = queries.recent(List.of(a), 10);

        assertThat(recent.events()).isEmpty();
        assertThat(recent.restricted()).isTrue();
    }

    @Test
    void aClusterTheCallerCannotSeeIsLeftOutWithoutAWord() {
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID member = fixture.member(fixture.team("orders", a, "orders.*"), "TEAM_VIEWER");
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));

        Recent recent = queries.recent(List.of(b), 10);

        assertThat(recent.events()).isEmpty();
        assertThat(recent.restricted()).isFalse();
    }
}
