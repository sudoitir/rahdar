package io.github.sudoitir.rahdar.feature.requests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.AnswerRequest;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.NewRequest;
import io.github.sudoitir.rahdar.feature.requests.web.RequestViews.RequestView;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PatternKind;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.SessionRequiredException;
import io.github.sudoitir.rahdar.kernel.security.TokenPrincipal;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.PatternRequest;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKindStore;
import io.github.sudoitir.rahdar.platform.clusters.ResourceCreated;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TeamAccessFixture;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqModule;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Who may ask, who hears of it and who may answer, against a real Postgres and real teams. */
@ExtendWith(AdminAuthenticationExtension.class)
class RequestServiceTest extends PostgresIntegrationTest {

    @Autowired
    RequestService requests;

    @Autowired
    RequestStore store;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ClusterKindStore kinds;

    @Autowired
    TeamService teamService;

    @Autowired
    RoleRepository roles;

    @Autowired
    AppUserRepository users;

    @Autowired
    UserRoleRepository userRoles;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PermissionResolver permissions;

    private TeamAccessFixture teams;
    private Authentication admin;
    private UUID kafka;
    private UUID rabbit;
    private UUID asker;
    private UUID owner;
    private UUID stranger;
    private UUID ownerAdmin;
    private UUID askerTeam;

    @BeforeEach
    void seed() {
        admin = SecurityContextHolder.getContext().getAuthentication();
        teams = new TeamAccessFixture(teamService, roles, users);
        kafka = cluster(KafkaModule.SYSTEM);
        kinds.replace(
                kafka,
                List.of(new KindInfo(
                        KindId.of("kafka.topic"), new KindName("Topic", "Topics"), ResourceClass.DESTINATION, null)));
        rabbit = cluster(RabbitMqModule.SYSTEM);
        kinds.replace(
                rabbit,
                List.of(
                        new KindInfo(
                                KindId.of("rabbitmq.vhost"),
                                new KindName("Virtual host", "Virtual hosts"),
                                ResourceClass.NAMESPACE,
                                null),
                        new KindInfo(
                                KindId.of("rabbitmq.queue"),
                                new KindName("Queue", "Queues"),
                                ResourceClass.SUBSCRIPTION,
                                KindId.of("rabbitmq.vhost"))));
        UUID owners = team("orders.#");
        owner = teams.member(owners, "TEAM_OPERATOR");
        ownerAdmin = teams.member(owners, "TEAM_ADMIN");
        askerTeam = team("billing.#");
        asker = teams.member(askerTeam, "TEAM_OPERATOR");
        stranger = member("ledger.#");
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.getContext().setAuthentication(admin);
        clusters.deleteById(kafka);
        clusters.deleteById(rabbit);
    }

    private UUID cluster(String system) {
        return clusters.save(new ClusterEntity(system, system + "-" + UUID.randomUUID(), null, null))
                .getId();
    }

    /** A user whose team owns the pattern on both clusters. */
    private UUID member(String pattern) {
        return teams.member(team(pattern), "TEAM_OPERATOR");
    }

    private UUID team(String pattern) {
        UUID team = teams.team("team", kafka, pattern);
        teamService.addPattern(team, new PatternRequest(rabbit, PatternKind.ANY, pattern));
        return team;
    }

    private UUID role(String name) {
        return roles.findByName(name).orElseThrow().getId();
    }

    private RequestView askForAccess(String name) {
        as(asker);
        return requests.ask(new NewRequest(kafka, "kafka.topic", name, "Invoices read it.", true, null));
    }

    private boolean askerReads(String name) {
        as(asker);
        return permissions.can(kafka, ResourceRef.destination(name), "destination:read");
    }

    private void as(UUID user) {
        SecurityContextHolder.getContext().setAuthentication(teams.session(user));
    }

    private RequestView askFor(String name) {
        as(asker);
        return requests.ask(new NewRequest(kafka, "kafka.topic", name, "Invoices need it.", null, null));
    }

    private List<String> inboxOf(UUID user) {
        return jdbc.queryForList(
                "SELECT title FROM inbox_item WHERE recipient_id = ? AND source = 'requests' ORDER BY id",
                String.class,
                user);
    }

    private List<Long> listed(boolean open) {
        return requests.list(open, 1, 50).data().stream().map(RequestView::id).toList();
    }

    @Test
    void theOwningTeamHearsOfARequestAnswersItAndTheAskerIsTold() {
        RequestView asked = askFor("orders.refunds");

        assertThat(asked.mine()).isTrue();
        assertThat(asked.mayAnswer()).isFalse();
        assertThat(asked.kindLabel()).isEqualTo("Topic");
        assertThat(inboxOf(owner)).singleElement().asString().endsWith("asks for orders.refunds");
        assertThat(inboxOf(stranger)).isEmpty();
        assertThat(inboxOf(asker)).isEmpty();

        as(owner);
        assertThat(listed(true)).containsExactly(asked.id());
        RequestView done = requests.answer(asked.id(), new AnswerRequest(true, null));

        assertThat(done.state()).isEqualTo("DONE");
        assertThat(inboxOf(asker)).containsExactly("Your request for orders.refunds: created");
        assertThat(inboxOf(owner)).containsExactly("Request for orders.refunds: created");
        assertThat(listed(true)).isEmpty();
        assertThat(listed(false)).containsExactly(asked.id());
        assertThatThrownBy(() -> requests.answer(asked.id(), new AnswerRequest(true, null)))
                .isInstanceOfSatisfying(
                        ConflictException.class, e -> assertThat(e.type()).isEqualTo(RequestsProblems.REQUEST_CLOSED));
    }

    @Test
    void creatingTheNameClosesEveryRequestForItAndNoOther() {
        long first = askFor("orders.refunds").id();
        long other = askFor("orders.returns").id();
        as(stranger);
        long second = requests.ask(
                        new NewRequest(kafka, "kafka.topic", "orders.refunds", "Ledger needs it.", null, null))
                .id();

        as(owner);
        events.publishEvent(new ResourceCreated(rabbit, ResourceType.DESTINATION, "orders.refunds"));
        events.publishEvent(new ResourceCreated(kafka, ResourceType.SUBSCRIPTION, "orders.refunds"));
        assertThat(listed(true)).containsExactly(second, other, first);
        events.publishEvent(new ResourceCreated(kafka, ResourceType.DESTINATION, "orders.refunds"));

        assertThat(listed(true)).containsExactly(other);
        assertThat(inboxOf(asker)).containsExactly("Your request for orders.refunds: created");
        assertThat(inboxOf(stranger)).containsExactly("Your request for orders.refunds: created");
    }

    @Test
    void anAdminOfTheOwningTeamGivesTheAskersTeamThatOneNameAndNoMore() {
        RequestView asked = askForAccess("orders.refunds");
        assertThat(asked.access()).isTrue();
        assertThat(asked.team().id()).isEqualTo(askerTeam);
        assertThat(asked.owner())
                .as("the asker is not told that someone owns it")
                .isNull();
        assertThat(inboxOf(ownerAdmin)).singleElement().asString().endsWith("asks for access to orders.refunds");
        assertThat(inboxOf(owner)).as("may create it, but not share it").isEmpty();
        assertThat(askerReads("orders.refunds")).isFalse();

        as(owner);
        assertThatThrownBy(() -> requests.give(asked.id(), role("TEAM_VIEWER"))).isInstanceOf(NotFoundException.class);
        as(ownerAdmin);
        assertThat(requests.read(asked.id()).owner()).isNotNull();
        RequestView given = requests.give(asked.id(), role("TEAM_VIEWER"));

        assertThat(given.state()).isEqualTo("DONE");
        assertThat(inboxOf(asker)).containsExactly("Your request for access to orders.refunds: given");
        assertThat(askerReads("orders.refunds")).isTrue();
        assertThat(askerReads("orders.returns")).isFalse();
        assertThat(permissions.can(kafka, ResourceRef.destination("orders.refunds"), "destination:delete"))
                .isFalse();
    }

    @Test
    void oneShareAnswersEveryMemberOfTheTeamWhoAsked() {
        UUID colleague = teams.member(askerTeam, "TEAM_OPERATOR");
        long first = askForAccess("orders.refunds").id();
        as(colleague);
        long second = requests.ask(
                        new NewRequest(kafka, "kafka.topic", "orders.refunds", "Audits read it.", true, askerTeam))
                .id();
        as(ownerAdmin);

        requests.give(second, role("TEAM_VIEWER"));

        assertThat(requests.read(first).state()).isEqualTo("DONE");
        assertThat(requests.read(second).state()).isEqualTo("DONE");
    }

    @Test
    void theAskerCannotGiveThemselvesAccess() {
        long id = askForAccess("orders.refunds").id();
        UUID viewer = role("TEAM_VIEWER");

        assertThatThrownBy(() -> requests.give(id, viewer)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> requests.answer(id, new AnswerRequest(false, "x")))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(askerReads("orders.refunds")).isFalse();
    }

    @Test
    void aRequestForAccessNamesOneThingAndATeamOfTheAsker() {
        for (String wide : List.of("orders.#", "#", "orders.*", "orders..refunds")) {
            assertThatThrownBy(() -> askForAccess(wide)).as(wide).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> askForAccess("billing.own")).isInstanceOf(IllegalArgumentException.class);
        as(asker);
        NewRequest foreign = new NewRequest(kafka, "kafka.topic", "orders.a", "x", true, UUID.randomUUID());
        assertThatThrownBy(() -> requests.ask(foreign))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type()).isEqualTo(RequestsProblems.REQUEST_NEEDS_TEAM));
    }

    @Test
    void askingForANameNobodyOwnsLooksTheSameToTheAskerAndCannotBeGiven() {
        RequestView asked = askForAccess("nobodys.topic");
        assertThat(asked.state()).isEqualTo("OPEN");
        assertThat(asked.owner()).isNull();

        SecurityContextHolder.getContext().setAuthentication(admin);
        UUID viewer = role("TEAM_VIEWER");
        assertThatThrownBy(() -> requests.give(asked.id(), viewer))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type()).isEqualTo(RequestsProblems.REQUEST_UNANSWERABLE));
    }

    @Test
    void aRequestForAccessIsNotAnsweredByCreatingTheNameNorByMarkingIt() {
        long id = askForAccess("orders.refunds").id();
        as(ownerAdmin);

        events.publishEvent(new ResourceCreated(kafka, ResourceType.DESTINATION, "orders.refunds"));
        assertThat(requests.read(id).state()).isEqualTo("OPEN");
        assertThatThrownBy(() -> requests.answer(id, new AnswerRequest(true, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(requests.answer(id, new AnswerRequest(false, "Use orders.events."))
                        .state())
                .isEqualTo("DECLINED");
    }

    @Test
    void aRequestDoesNotExistForWhoeverNeitherMadeItNorMayAnswer() {
        long id = askFor("orders.refunds").id();

        as(stranger);

        assertThat(listed(true)).isEmpty();
        assertThatThrownBy(() -> requests.read(id)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> requests.answer(id, new AnswerRequest(true, null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> requests.withdraw(id)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theAskerCannotAnswerTheirOwnButMayWithdrawIt() {
        long id = askFor("orders.refunds").id();

        assertThatThrownBy(() -> requests.answer(id, new AnswerRequest(true, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(requests.withdraw(id).state()).isEqualTo("WITHDRAWN");
        assertThat(askFor("orders.refunds").id()).isNotEqualTo(id);
    }

    @Test
    void oneNameIsAskedForOnceAndADeclineSaysWhy() {
        long id = askFor("orders.refunds").id();
        assertThatThrownBy(() -> askFor("orders.refunds")).isInstanceOf(ConflictException.class);

        as(owner);
        assertThatThrownBy(() -> requests.answer(id, new AnswerRequest(false, " ")))
                .isInstanceOf(IllegalArgumentException.class);
        requests.answer(id, new AnswerRequest(false, "Use orders.events."));

        as(asker);
        assertThat(requests.read(id).answer()).isEqualTo("Use orders.events.");
    }

    @Test
    void theAuditTrailDoesNotRepeatWhyItWasAskedForOrDeclined() {
        long id = askFor("orders.refunds").id();
        as(owner);
        requests.answer(id, new AnswerRequest(false, "Use orders.events."));

        assertThat(jdbc.queryForList(
                        "SELECT to_jsonb(a)::text FROM audit_event a WHERE cluster_id = ? AND action LIKE 'REQUEST_%'",
                        String.class, kafka))
                .hasSize(2)
                .noneMatch(row -> row.contains("Invoices need it") || row.contains("Use orders.events"));
    }

    @Test
    void anOwnerWhoMayAlsoCreateAnywhereIsStillTold() {
        UUID adminRole = roles.findByName("ADMIN").orElseThrow().getId();
        userRoles.save(new UserRoleEntity(owner, adminRole, "GLOBAL", ScopeIds.GLOBAL));

        askFor("orders.refunds");

        assertThat(inboxOf(owner)).hasSize(1);
    }

    @Test
    void anApiKeyIsNotItsOwnerHere() {
        long id = askFor("orders.refunds").id();
        TokenPrincipal key = new TokenPrincipal(asker, "member", Set.of(), UUID.randomUUID(), "ci", Set.of());
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(key, null, Set.of()));
        NewRequest more = new NewRequest(kafka, "kafka.topic", "orders.more", "x", null, null);

        // The key sees no cluster, so asking ends there; what is its owner's is not found or needs a session.
        assertThatThrownBy(() -> requests.ask(more)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> requests.withdraw(id)).isInstanceOf(SessionRequiredException.class);
        assertThatThrownBy(() -> requests.read(id)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aNameNobodyOwnsReachesThoseWhoMayCreateAnything() {
        askFor("nobodys.topic");

        assertThat(inboxOf(owner)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM inbox_item WHERE source = 'requests' AND title LIKE '%nobodys.topic'",
                        Integer.class))
                .isPositive();
    }

    @Test
    void aTeamMemberCannotAnswerWhereCreatingNeedsTheWholeCluster() {
        as(asker);
        long id = requests.ask(
                        new NewRequest(rabbit, "rabbitmq.queue", "orders.refunds", "Invoices need it.", null, null))
                .id();

        as(owner);

        assertThat(inboxOf(owner)).isEmpty();
        assertThatThrownBy(() -> requests.read(id)).isInstanceOf(NotFoundException.class);
        SecurityContextHolder.getContext().setAuthentication(admin);
        assertThat(requests.answer(id, new AnswerRequest(true, null)).state()).isEqualTo("DONE");
    }

    @Test
    void anOpenRequestOutlivesTheRetentionAndAnAnsweredOneDoesNot() {
        long open = askFor("orders.refunds").id();
        long closed = askFor("orders.returns").id();
        requests.withdraw(closed);

        store.purgeBatch(Instant.now().plus(1, ChronoUnit.DAYS), 100);

        assertThat(requests.read(open).state()).isEqualTo("OPEN");
        assertThatThrownBy(() -> requests.read(closed)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aKindTheClusterDoesNotHaveCannotBeAskedFor() {
        as(asker);
        NewRequest wrong = new NewRequest(kafka, "artemis.queue", "orders.refunds", "x", null, null);
        assertThatThrownBy(() -> requests.ask(wrong)).isInstanceOf(IllegalArgumentException.class);
    }
}
