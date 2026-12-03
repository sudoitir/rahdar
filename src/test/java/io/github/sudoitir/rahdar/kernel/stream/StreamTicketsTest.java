package io.github.sudoitir.rahdar.kernel.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A ticket issued by one replica is redeemed by another, once (ADR-0064, ADR-0152). The store holds no ticket of its
 * own, so two instances on one database stand for two replicas.
 */
class StreamTicketsTest extends PostgresIntegrationTest {

    private static final List<String> KINDS = List.of("sql.query", "sql.tail");

    @Autowired
    JdbcTemplate jdbc;

    private final UUID cluster = UUID.randomUUID();

    @Test
    void aTicketIssuedOnOneReplicaIsRedeemedOnceOnAnother() {
        StreamTickets a = new StreamTickets(mock(ActorResolver.class), jdbc);
        StreamTickets b = new StreamTickets(mock(ActorResolver.class), jdbc);
        UUID id = a.issue(cluster, "sql.tail", "SELECT * FROM \"ORDERS\"", "alice");

        assertThat(b.redeem(id, cluster, "alice", KINDS)).hasValueSatisfying(ticket -> {
            assertThat(ticket.payload()).isEqualTo("SELECT * FROM \"ORDERS\"");
            assertThat(ticket.kind()).isEqualTo("sql.tail");
        });
        assertThat(a.redeem(id, cluster, "alice", KINDS)).isEmpty();
        assertThat(b.redeem(id, cluster, "alice", KINDS)).isEmpty();
    }

    @Test
    void aTicketIsRedeemedOnlyByItsOwnerForItsClusterAndKind() {
        StreamTickets tickets = new StreamTickets(mock(ActorResolver.class), jdbc);
        UUID id = tickets.issue(cluster, "sql.query", "SELECT 1", "alice");

        assertThat(tickets.redeem(id, cluster, "mallory", KINDS)).isEmpty();
        assertThat(tickets.redeem(id, UUID.randomUUID(), "alice", KINDS)).isEmpty();
        assertThat(tickets.redeem(id, cluster, "alice", List.of("log.tail"))).isEmpty();
        assertThat(tickets.redeem(id, cluster, "alice", KINDS)).isPresent();
    }

    @Test
    void anExpiredTicketIsNotRedeemed() {
        StreamTickets tickets = new StreamTickets(mock(ActorResolver.class), jdbc);
        UUID id = tickets.issue(cluster, "sql.query", "SELECT 1", "alice");
        jdbc.update("UPDATE stream_ticket SET expires_at = now() - interval '1 second' WHERE id = ?", id);

        assertThat(tickets.redeem(id, cluster, "alice", KINDS)).isEmpty();
    }
}
