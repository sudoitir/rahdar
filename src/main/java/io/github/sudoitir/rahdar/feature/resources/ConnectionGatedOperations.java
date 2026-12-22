package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.rahdar.feature.resources.ConnectionControlService.CloseResult;
import io.github.sudoitir.rahdar.feature.resources.ConnectionControlService.ConnectionCloseParams;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOperation;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated closes of a connection, a channel, a consumer's connection and every consumer of a destination, as {@code
 * connection.close} (ADR-0057). Destructive, because the clients are cut off; one on a destination also acts on many.
 */
@Configuration(proxyBeanMethods = false)
class ConnectionGatedOperations {

    @Bean
    GatedOperation<ConnectionCloseParams> connectionCloseOperation(
            ConnectionControlService connections, ClusterEnvironmentIndex clusters) {
        return new ClusterOperation<>(
                "connection.close",
                ConnectionCloseParams.class,
                ConnectionCloseParams::clusterId,
                p -> p.kind().capped() ? Set.of(Trait.DESTRUCTIVE, Trait.BULK) : Set.of(Trait.DESTRUCTIVE),
                ConnectionGatedOperations::what,
                ConnectionGatedOperations::rows,
                connections::effectOf,
                p -> requireDone(connections.close(p)),
                clusters);
    }

    private static String what(ConnectionCloseParams p) {
        String who = p.client() == null ? p.target() : p.client();
        return switch (p.kind()) {
            case CONNECTION -> "Close the connection of " + who;
            case CHANNEL -> "Close a channel of " + who;
            case CONSUMER -> "Close the connection behind a consumer of " + who;
            case DESTINATION -> "Close every consumer of " + p.target();
        };
    }

    private static List<DisplayRow> rows(ConnectionCloseParams p) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of(
                switch (p.kind()) {
                    case CONNECTION -> "Connection";
                    case CHANNEL -> "Channel";
                    case CONSUMER -> "Consumer";
                    case DESTINATION -> "Destination";
                },
                p.target()));
        if (p.client() != null) {
            rows.add(DisplayRow.of("Client", p.client()));
        }
        if (p.user() != null) {
            rows.add(DisplayRow.of("User", p.user()));
        }
        if (p.override()) {
            rows.add(DisplayRow.of("Over the bulk limit", "allowed"));
        }
        return rows;
    }

    private static void requireDone(Attempt<CloseResult> attempt) {
        switch (attempt) {
            case Attempt.Failed<CloseResult>(var kind, var detail) -> throw new BrokerConnectionException(kind, detail);
            case Attempt.Ok<CloseResult>(var result) -> ClusterOperation.requireDone(result.outcome());
        }
    }
}
