package io.github.sudoitir.rahdar.feature.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.sudoitir.rahdar.feature.flow.ApplicationName.By;
import io.github.sudoitir.rahdar.feature.flow.ClientEdges.Kind;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.Route;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.RouteKind;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Client;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownClient;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownRoute;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Read;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** {@link KnownLinks} against a real Postgres: it adds, never takes away, stays bounded and forgets with age. */
class KnownLinksTest extends PostgresIntegrationTest {

    @Autowired
    KnownLinks links;

    @Autowired
    KnownLinksStore store;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    private final UUID clusterId = UUID.randomUUID();
    private final UUID nodeId = UUID.randomUUID();
    private final Instant t0 = Instant.parse("2026-09-14T10:00:00Z");
    private final Instant t1 = t0.plus(Duration.ofMinutes(10));

    @BeforeEach
    void cluster() {
        jdbc.update(
                "INSERT INTO cluster (id, name, system) VALUES (:id, :name, 'artemis')",
                Map.of("id", clusterId, "name", "known-links-" + clusterId));
        jdbc.update(
                "INSERT INTO broker_node (id, cluster_id, name) VALUES (:id, :c, 'node-a')",
                Map.of("id", nodeId, "c", clusterId));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM cluster WHERE id = :id", Map.of("id", clusterId));
    }

    @Test
    void keepsAClientThatIsGoneWithTheTimeItWasLastSeen() {
        links.record(clusterId, read(t0, null), List.of(client("billing"), client("audit")), List.of());
        links.record(clusterId, read(t1, null), List.of(client("billing")), List.of());

        assertThat(links.clients(clusterId))
                .extracting(k -> k.client().application().name(), KnownClient::firstSeen, KnownClient::lastSeen)
                .containsExactlyInAnyOrder(tuple("billing", t0, t1), tuple("audit", t0, t0));
    }

    @Test
    void aFailedReadTakesNothingAwayAndSaysWhy() {
        links.record(clusterId, read(t0, null), List.of(client("billing")), List.of(bridge(true)));
        links.record(clusterId, read(t1, "UNREACHABLE"), List.of(), List.of());

        assertThat(links.clients(clusterId)).hasSize(1);
        assertThat(links.routes(clusterId)).hasSize(1);
        assertThat(links.reads(clusterId)).containsExactly(new Read(nodeId, t1, "UNREACHABLE", false));
    }

    @Test
    void aRouteKeepsItsRowWhenItsLinkGoesDown() {
        links.record(clusterId, read(t0, null), List.of(), List.of(bridge(true)));
        links.record(clusterId, read(t1, null), List.of(), List.of(bridge(false)));

        assertThat(links.routes(clusterId)).singleElement().satisfies(r -> {
            assertThat(r.connected()).isFalse();
            assertThat(r.firstSeen()).isEqualTo(t0);
            assertThat(r.lastSeen()).isEqualTo(t1);
        });
    }

    @Test
    void pastTheLimitItKeepsTheKnownOnesCurrentAndSaysThatItIsCut() {
        jdbc.update("""
                INSERT INTO flow_known_client
                  (first_seen_at, last_seen_at, kind, application, named_by, destination, cluster_id)
                SELECT now(), now(), 'CONSUME', 'app-' || g, 'CLIENT_ID', 'orders', :c
                  FROM generate_series(1, :n) g
                """, Map.of("c", clusterId, "n", KnownLinks.MAX_CLIENTS - 1));

        links.record(clusterId, read(t0, null), List.of(client("a-last-to-fit"), client("b-one-too-many")), List.of());
        links.record(clusterId, read(t1, null), List.of(client("a-last-to-fit"), client("b-one-too-many")), List.of());

        assertThat(links.clients(clusterId))
                .hasSize(KnownLinks.MAX_CLIENTS)
                .filteredOn(k -> k.lastSeen().equals(t1))
                .extracting(k -> k.client().application().name())
                .containsExactly("a-last-to-fit");
        assertThat(links.reads(clusterId))
                .singleElement()
                .satisfies(r -> assertThat(r.clientsCut()).isTrue());
    }

    @Test
    void aNameTooLongForTheIndexIsLeftOutAndTheRestIsKept() {
        // Random, because the database compresses a repeated letter until it fits.
        String tooLong = new Random(1)
                .ints(3_000, 'a', 'z' + 1)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
        Client huge = new Client(Kind.CONSUME, new ApplicationName("audit", By.CLIENT_ID), tooLong, "");

        links.record(clusterId, read(t0, null), List.of(huge, client("billing")), List.of());

        assertThat(links.clients(clusterId))
                .extracting(k -> k.client().application().name())
                .containsExactly("billing");
        assertThat(links.reads(clusterId)).containsExactly(new Read(nodeId, t0, null, true));
    }

    @Test
    void aRouteThatIsDownOnOneNodeStaysDownThereWhenAnotherNodeHasItUp() {
        UUID other = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO broker_node (id, cluster_id, name) VALUES (:id, :c, 'node-b')",
                Map.of("id", other, "c", clusterId));

        links.record(clusterId, read(t0, null), List.of(), List.of(bridge(false)));
        links.record(clusterId, new Read(other, t0, null, false), List.of(), List.of(bridge(true)));

        assertThat(links.routes(clusterId))
                .extracting(KnownRoute::nodeId, KnownRoute::connected)
                .containsExactlyInAnyOrder(tuple(nodeId, false), tuple(other, true));
    }

    @Test
    void forgetsWhatHasNotBeenSeenForTheRetention() {
        links.record(clusterId, read(t0, null), List.of(client("audit")), List.of(bridge(true)));
        links.record(clusterId, read(t1, null), List.of(client("billing")), List.of());

        while (store.purgeBatch(t1, 100) > 0) {
            // Until nothing is left to remove, as the data lifecycle does.
        }

        assertThat(links.clients(clusterId))
                .extracting(k -> k.client().application().name())
                .containsExactly("billing");
        assertThat(links.routes(clusterId)).isEmpty();
    }

    private Read read(Instant at, String errorKind) {
        return new Read(nodeId, at, errorKind, false);
    }

    private static Client client(String name) {
        return new Client(Kind.CONSUME, new ApplicationName(name, By.CLIENT_ID), "orders", "orders.eu");
    }

    private static Route bridge(boolean connected) {
        return new Route(RouteKind.BRIDGE, "to-us", "orders", "orders", null, null, false, connected, 0, null);
    }
}
