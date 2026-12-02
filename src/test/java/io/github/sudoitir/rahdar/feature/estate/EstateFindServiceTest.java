package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FindResult;
import io.github.sudoitir.rahdar.kernel.security.internal.TeamService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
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
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Find across clusters, against a real Postgres, with the brokers unreachable. */
@ExtendWith(AdminAuthenticationExtension.class)
class EstateFindServiceTest extends PostgresIntegrationTest {

    @MockitoBean
    BrokerGateway gateway;

    @Autowired
    EstateFindService find;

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

    @Test
    void aQueryOfOneCharacterIsRefused() {
        assertThatThrownBy(() -> find.find("o", null, null)).isInstanceOf(QueryTooShortException.class);
        assertThatThrownBy(() -> find.find(" ", null, null)).isInstanceOf(QueryTooShortException.class);
        assertThatThrownBy(() -> find.find(null, null, null)).isInstanceOf(QueryTooShortException.class);
    }

    @Test
    void prefixMatchesRankBeforeSubstringMatches() {
        FindResult result = find.find("orders", List.of("subscription"), null);

        assertThat(result.items()).extracting(i -> i.name()).containsExactly("orders.created", "ledger-orders");
        assertThat(result.truncated()).isZero();
    }

    @Test
    void aTopicWithNoConsumerGroupIsFoundNamingItsCluster() {
        FindResult result = find.find("LONELY", null, null);

        assertThat(result.items()).singleElement().satisfies(i -> {
            assertThat(i.kind()).isEqualTo("destination");
            assertThat(i.kindLabel()).isEqualTo("topic");
            assertThat(i.cluster().id()).isEqualTo(kafka);
        });
    }

    @Test
    void aSubscriptionIsFoundByTheDestinationItReads() {
        FindResult result = find.find("payments", List.of("subscription"), null);

        assertThat(result.items()).extracting(i -> i.name()).contains("payments.q");
    }

    @Test
    void theLimitCapsTheResultsAndSaysHowManyMoreMatched() {
        FindResult result = find.find("orders", null, 1);

        assertThat(result.items()).hasSize(1);
        assertThat(result.truncated()).isGreaterThanOrEqualTo(2);
        assertThat(find.find("orders", null, 500).items().size()).isLessThanOrEqualTo(EstateFindService.MAX_LIMIT);
    }

    @Test
    void aNameOnAClusterTheCallerCannotSeeIsNotFoundAndNothingSaysOneWasWithheld() {
        TeamAccessFixture fixture = new TeamAccessFixture(teamService, roles, users);
        UUID member = fixture.member(fixture.team("payments", artemis, "payments.*"), "TEAM_VIEWER");
        SecurityContextHolder.getContext().setAuthentication(fixture.session(member));

        assertThat(find.find("lonely", null, null).items()).isEmpty();
        assertThat(find.find("lonely", null, null).truncated()).isZero();
        assertThat(find.find("orders", null, null).items()).isEmpty();
        assertThat(find.find("payments", List.of("subscription"), null).items())
                .extracting(i -> i.name())
                .containsExactly("payments.q");
    }
}
