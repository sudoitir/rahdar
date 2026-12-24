package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.estate.EstateCatalogService.Wanted;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.CatalogItem;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.CatalogPage;
import io.github.sudoitir.rahdar.feature.resources.ResourceDescriptionService;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.DescriptionRequest;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.DescriptionView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.InvalidResourceIdException;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKindStore;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TeamAccessFixture;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The catalog and its descriptions, against a real Postgres, with the brokers unreachable. */
@ExtendWith(AdminAuthenticationExtension.class)
class EstateCatalogTest extends PostgresIntegrationTest {

    @MockitoBean
    BrokerGateway gateway;

    @Autowired
    ClusterKindStore kindStore;

    @Autowired
    EstateCatalogService catalog;

    @Autowired
    ResourceDescriptionService descriptions;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    QueueSnapshotUpsert upsert;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    @Autowired
    TeamService teamService;

    @Autowired
    RoleRepository roles;

    @Autowired
    AppUserRepository users;

    private final List<UUID> created = new ArrayList<>();
    private Authentication admin;
    private UUID artemis;
    private UUID kafka;

    @BeforeEach
    void seed() {
        when(gateway.cluster(any())).thenThrow(new IllegalStateException("no broker is reachable in this test"));
        admin = SecurityContextHolder.getContext().getAuthentication();
        artemis = cluster(ArtemisModule.SYSTEM, "artemis");
        kafka = cluster(KafkaModule.SYSTEM, "kafka");
        kindStore.replace(
                artemis,
                List.of(
                        new KindInfo(
                                KindId.of("artemis.address"),
                                new KindName("Address", "Addresses"),
                                ResourceClass.DESTINATION,
                                null),
                        new KindInfo(
                                KindId.of("artemis.queue"),
                                new KindName("Queue", "Queues"),
                                ResourceClass.SUBSCRIPTION,
                                null)));
        kindStore.replace(
                kafka,
                List.of(new KindInfo(
                        KindId.of("kafka.topic"), new KindName("Topic", "Topics"), ResourceClass.DESTINATION, null)));
        UUID node = nodes.findByClusterIdOrderByNameAsc(artemis).getFirst().getId();
        upsert.upsertBatch(List.of(
                queue(artemis, node, "orders.created", "orders"),
                queue(artemis, node, "ledger-orders", "ledger"),
                queue(artemis, node, "payments.q", "payments")));
        for (String topic : List.of("orders-events", "lonely-topic-nobody-reads")) {
            jdbc.update(
                    "INSERT INTO destination_name (name, kind, kind_label, cluster_id) VALUES (:n, 'kafka.topic', 'topic', :c)",
                    Map.of("n", topic, "c", kafka));
        }
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.getContext().setAuthentication(admin);
        created.forEach(clusters::deleteById);
    }

    private UUID cluster(String system, String name) {
        UUID id = clusters.save(new ClusterEntity(system, name + "-" + UUID.randomUUID(), null, null))
                .getId();
        created.add(id);
        nodes.save(BrokerNodeEntity.fromSeed(id, "n1", "NONE", "native-" + id));
        return id;
    }

    private static QueueRow queue(UUID cluster, UUID node, String name, String address) {
        return new QueueRow(
                cluster, node, address, name, "ANYCAST", true, 1L, 0, 0, 0, 0, 0, 0, false, "artemis.queue", Map.of());
    }

    private static DescriptionRequest says(String text, String link, List<String> tags, DescriptionView seen) {
        return new DescriptionRequest(text, link, tags, seen == null ? null : seen.at());
    }

    private CatalogPage list(String q, UUID cluster, Wanted wanted) {
        return catalog.list(
                ResourceQuery.of(q, null, null, null),
                new Wanted(cluster, wanted.type(), wanted.team(), wanted.unowned(), wanted.tag()));
    }

    private static final Wanted ALL = new Wanted(null, null, null, null, null);

    private static List<String> names(CatalogPage page) {
        return page.items().data().stream().map(CatalogItem::name).toList();
    }

    @Test
    void aTopicAndAQueueAreListedAndFoundByWhatIsSaidOfThem() {
        descriptions.describe(
                kafka,
                "kafka.topic",
                "orders-events",
                says(
                        "Every order, once.",
                        "https://wiki.example/orders",
                        List.of("Billing", " billing ", "pii"),
                        null));

        CatalogPage every = list(null, kafka, ALL);
        CatalogPage byText = list("every order", kafka, ALL);
        CatalogPage byTag = list(null, kafka, new Wanted(null, null, null, null, "BILLING"));

        assertThat(names(every)).containsExactly("lonely-topic-nobody-reads", "orders-events");
        assertThat(names(byText)).containsExactly("orders-events");
        assertThat(names(byTag)).containsExactly("orders-events");
        assertThat(byTag.tags()).containsExactly("billing", "pii");
        assertThat(byTag.items().data().getFirst().description().link()).isEqualTo("https://wiki.example/orders");
        assertThat(names(list(null, artemis, new Wanted(null, ResourceType.SUBSCRIPTION, null, null, null))))
                .containsExactly("ledger-orders", "orders.created", "payments.q");
    }

    @Test
    void aClusterThatWasNeverListedIsNamedAsShort() {
        assertThat(list(null, kafka, ALL).items().gaps())
                .anySatisfy(g -> assertThat(g.reason()).startsWith("kafka-").contains("not been listed yet"));
        jdbc.update(
                "INSERT INTO discovery_status (destinations_read_at, cluster_id) VALUES (now(), :c)",
                Map.of("c", kafka));
        assertThat(list(null, kafka, ALL).items().gaps())
                .noneSatisfy(g -> assertThat(g.reason()).contains("not been listed yet"));
    }

    @Test
    void twoOfOneNameInTwoNamespacesAreTwoRowsWithTheirOwnDescriptions() {
        exchangesInVirtualHosts();
        jdbc.update(
                "INSERT INTO destination_name (name, kind, kind_label, paths, cluster_id)"
                        + " VALUES ('orders', 'rabbitmq.exchange', 'exchange', ARRAY['prod/orders', 'test/orders'], :c)",
                Map.of("c", kafka));
        descriptions.describe(kafka, "rabbitmq.exchange", "test/orders", says("Try it here.", null, null, null));

        List<CatalogItem> rows = list("orders", kafka, ALL).items().data().stream()
                .filter(i -> i.name().equals("orders"))
                .toList();

        assertThat(rows).extracting(CatalogItem::namespace).containsExactly("prod", "test");
        assertThat(rows)
                .extracting(CatalogItem::id)
                .containsExactly("rabbitmq.exchange/prod/orders", "rabbitmq.exchange/test/orders");
        assertThat(rows).extracting(i -> i.description().text()).containsExactly(null, "Try it here.");
        DescriptionRequest nowhere = says("x", null, null, null);
        assertThatThrownBy(() -> descriptions.describe(kafka, "rabbitmq.exchange", "stage/orders", nowhere))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void aNameWhoseNamespaceIsNotKnownYetIsMissingAndCannotBeDescribed() {
        exchangesInVirtualHosts();
        jdbc.update(
                "INSERT INTO destination_name (name, kind, kind_label, cluster_id)"
                        + " VALUES ('orders', 'rabbitmq.exchange', 'exchange', :c)",
                Map.of("c", kafka));

        CatalogPage page = list(null, kafka, ALL);

        assertThat(names(page)).doesNotContain("orders");
        assertThat(page.items().gaps())
                .anySatisfy(g -> assertThat(g.reason()).contains("Some of its destinations have not been listed yet"));
        DescriptionRequest early = says("x", null, null, null);
        assertThatThrownBy(() -> descriptions.describe(kafka, "rabbitmq.exchange", "orders", early))
                .isInstanceOf(InvalidResourceIdException.class);
    }

    private void exchangesInVirtualHosts() {
        KindId vhost = KindId.of("rabbitmq.vhost");
        kindStore.replace(
                kafka,
                List.of(
                        new KindInfo(
                                vhost, new KindName("Virtual host", "Virtual hosts"), ResourceClass.NAMESPACE, null),
                        new KindInfo(
                                KindId.of("rabbitmq.exchange"),
                                new KindName("Exchange", "Exchanges"),
                                ResourceClass.DESTINATION,
                                vhost)));
    }

    @Test
    void aSubscriptionNamesWhatItReads() {
        assertThat(list("orders.created", artemis, ALL).items().data())
                .extracting(CatalogItem::destination)
                .containsExactly("orders");
    }

    @Test
    void subscriptionsNotReadYetAreSaidToBeMissing() {
        assertThat(list(null, kafka, new Wanted(null, ResourceType.SUBSCRIPTION, null, null, null))
                        .items()
                        .gaps())
                .anySatisfy(g -> assertThat(g.reason()).contains("subscriptions have not been read yet"));
    }

    @Test
    void theIdOfARowDescribesThatRow() {
        for (CatalogItem item : list(null, null, ALL).items().data()) {
            if (!item.cluster().id().equals(kafka) && !item.cluster().id().equals(artemis)) {
                continue;
            }
            int slash = item.id().indexOf('/');
            descriptions.describe(
                    item.cluster().id(),
                    item.id().substring(0, slash),
                    item.id().substring(slash + 1),
                    says("about " + item.name(), null, null, null));
        }

        assertThat(list(null, kafka, ALL).items().data())
                .isNotEmpty()
                .allSatisfy(i -> assertThat(i.description().text()).isEqualTo("about " + i.name()));
        assertThat(list(null, artemis, ALL).items().data())
                .hasSize(3)
                .allSatisfy(i -> assertThat(i.description().text()).isEqualTo("about " + i.name()));
    }

    @Test
    void theOwnerIsTheTeamWhosePatternCoversTheName() {
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID team = fixture.team("payments", artemis, "payments.*");

        CatalogPage owned = list(null, artemis, new Wanted(null, null, team, null, null));
        CatalogPage unowned = list(null, artemis, new Wanted(null, null, null, true, null));

        assertThat(names(owned)).containsExactly("payments.q");
        assertThat(names(unowned)).containsExactly("ledger-orders", "orders.created");
        assertThat(unowned.owners()).extracting(TeamRef::id).containsExactly(team);
    }

    @Test
    void whatTheCallerMayNotReadIsNotThereAndNeitherAreItsTags() {
        descriptions.describe(artemis, "artemis.queue", "orders.created", says(null, null, List.of("secret"), null));
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID member = fixture.member(fixture.team("payments", artemis, "payments.*"), "TEAM_VIEWER");
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));

        CatalogPage seen = list(null, null, ALL);

        assertThat(names(seen)).containsExactly("payments.q");
        assertThat(seen.tags()).isEmpty();
        assertThatThrownBy(() -> descriptions.read(artemis, "artemis.queue", "orders.created"))
                .isInstanceOfAny(AccessDeniedException.class, NotFoundException.class);
        DescriptionRequest change = says("mine", null, null, null);
        assertThatThrownBy(() -> descriptions.describe(artemis, "artemis.queue", "payments.q", change))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aChangeOfWhatSomeoneElseChangedSinceIsRefused() {
        DescriptionView first =
                descriptions.describe(kafka, "kafka.topic", "orders-events", says("one", null, null, null));
        DescriptionView second =
                descriptions.describe(kafka, "kafka.topic", "orders-events", says("two", null, null, first));

        DescriptionRequest late = says("three", null, null, first);
        assertThatThrownBy(() -> descriptions.describe(kafka, "kafka.topic", "orders-events", late))
                .isInstanceOf(StalePreviewException.class);
        DescriptionRequest blind = says("four", null, null, null);
        assertThatThrownBy(() -> descriptions.describe(kafka, "kafka.topic", "orders-events", blind))
                .isInstanceOf(StalePreviewException.class);

        assertThat(descriptions.read(kafka, "kafka.topic", "orders-events")).isEqualTo(second);
    }

    @Test
    void sayingNothingRemovesItAndEveryChangeIsAudited() {
        DescriptionView first =
                descriptions.describe(kafka, "kafka.topic", "orders-events", says("one", null, null, null));
        descriptions.describe(kafka, "kafka.topic", "orders-events", says("one", null, List.of(), first));
        DescriptionView gone =
                descriptions.describe(kafka, "kafka.topic", "orders-events", says(" ", "", List.of(" "), first));

        assertThat(gone.at()).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM resource_description WHERE cluster_id = :c",
                        Map.of("c", kafka),
                        Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE cluster_id = :c AND action = 'RESOURCE_DESCRIBE'",
                        Map.of("c", kafka),
                        Integer.class))
                .isEqualTo(2);
    }

    @Test
    void anUnknownNameAndALinkThatIsNoWebAddressAreRefused() {
        DescriptionRequest fine = says("x", null, null, null);
        assertThatThrownBy(() -> descriptions.describe(kafka, "kafka.topic", "nowhere", fine))
                .isInstanceOf(NotFoundException.class);
        DescriptionRequest script = says("x", "javascript:alert(1)", null, null);
        assertThatThrownBy(() -> descriptions.describe(kafka, "kafka.topic", "orders-events", script))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("http");
    }
}
