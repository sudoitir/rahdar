package io.github.sudoitir.rahdar.kernel.stream;

import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Short-lived references to a request, so that opening a stream never puts what the request carries in a URL
 * (ADR-0064, ADR-0241).
 *
 * <p>An {@code EventSource} can only issue a GET, so a stream that depends on what the caller typed (an SQL query, a
 * log filter) first takes a POST and gets a ticket to open the stream with. Otherwise the predicates, and so the
 * values being searched for, would be written into every proxy access log on the path, and a long one would hit a URL
 * length limit. A ticket is opaque, single-use, bound to its owner and cluster, and expires in a minute. What it
 * stands for is a {@code kind} and an opaque {@code payload}: the module that issues it says what they mean.
 *
 * <p>Kept in an unlogged table, so that the request that issues a ticket and the stream that redeems it may reach
 * different replicas (ADR-0152). Redeeming is one {@code DELETE ... RETURNING}, so a ticket is used once however many
 * replicas race for it. The rows that expire unredeemed are purged by the data lifecycle
 * ({@link StreamTicketStore}).
 */
@Component
@RequiredArgsConstructor
public class StreamTickets {

    /** What a redeemed ticket stands for. */
    public record Ticket(String kind, String payload) {}

    private final ActorResolver actors;
    private final JdbcTemplate jdbc;

    /** Valid for a minute: long enough for the browser to open the stream, short enough to be worthless if leaked. */
    public UUID issue(UUID clusterId, String kind, String payload, String owner) {
        // A bearer handle: the id is the credential, so it stays a random v4 UUID.
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO stream_ticket (expires_at, kind, owner, payload, id, cluster_id)"
                        + " VALUES (now() + interval '1 minute', ?, ?, ?, ?, ?)",
                kind,
                owner,
                payload,
                id,
                clusterId);
        return id;
    }

    /**
     * Redeem a ticket of one of these kinds. Single use: a second attempt with the same id finds nothing, and neither
     * does one for another cluster, by another owner, of another kind, or after the ticket expired.
     */
    public Optional<Ticket> redeem(UUID id, UUID clusterId, String owner, List<String> kinds) {
        String placeholders = String.join(",", Collections.nCopies(kinds.size(), "?"));
        Object[] args = new Object[3 + kinds.size()];
        args[0] = id;
        args[1] = clusterId;
        args[2] = owner;
        for (int i = 0; i < kinds.size(); i++) {
            args[3 + i] = kinds.get(i);
        }
        return jdbc
                .query(
                        "DELETE FROM stream_ticket WHERE id = ? AND cluster_id = ? AND owner = ?" + " AND kind IN ("
                                + placeholders + ") AND expires_at > now() RETURNING kind, payload",
                        (rs, row) -> new Ticket(rs.getString("kind"), rs.getString("payload")),
                        args)
                .stream()
                .findFirst();
    }

    /** The caller to bind a ticket to: the same name when it is issued and when it is redeemed. */
    public String currentOwner() {
        return actors.resolve().username();
    }
}
