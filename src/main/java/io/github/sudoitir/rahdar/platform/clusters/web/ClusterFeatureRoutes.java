package io.github.sudoitir.rahdar.platform.clusters.web;

import static io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds.*;

import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Which cluster feature a request acts through, by method and path (ADR-0258). A request that changes the broker, or
 * reads through a feature of its own, is refused when the cluster's ledger says the feature is unavailable. The table
 * lists only paths whose feature is certain: a path that serves several features (an action named in the path, a
 * resource kind that decides) is checked by the service that knows which.
 */
final class ClusterFeatureRoutes {

    static final String PREFIX = "/api/{version}/clusters/{clusterId}";

    /** Every mutating method: a preview is refused with the write it previews, since neither can run. */
    private static final List<HttpMethod> WRITES =
            List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE);

    private record Route(List<HttpMethod> methods, PathPattern pattern, String feature) {}

    private static final List<Route> ROUTES = List.of(
            writes("/subscriptions", SUBSCRIPTIONS_MANAGE),
            writes("/destinations", DESTINATIONS_MANAGE),
            writes("/destinations/*/*:truncate", MESSAGES_PURGE),
            writes("/resources/*/*:purge", MESSAGES_PURGE),
            writes("/resources/*/*:close", CONNECTIONS_CLOSE),
            writes("/resources/*/*/messages", MESSAGES_SEND),
            writes("/resources/*/*/messages/produce/**", MESSAGES_SEND),
            writes("/resources/*/*/messages:move", MESSAGES_MOVE),
            writes("/resources/*/*/messages:retry", MESSAGES_MOVE),
            writes("/resources/*/*/messages:delete", MESSAGES_DELETE),
            writes("/resources/*/*/messages:expire", MESSAGES_DELETE),
            writes("/artemis/diverts/**", ROUTING_MANAGE),
            writes("/artemis/config/apply", ARTEMIS_CONFIGURATION_APPLY),
            writes("/transfers/**", TRANSFERS),
            writes("/kafka/schemas/**", KAFKA_SCHEMAS_MANAGE),
            writes("/kafka/schemas:*", KAFKA_SCHEMAS_MANAGE),
            writes("/kafka/quotas:*", KAFKA_QUOTAS_MANAGE),
            writes("/kafka/connect/**", KAFKA_CONNECTORS_MANAGE),
            writes("/kafka/topics/*/config:*", KAFKA_CONFIG_MANAGE),
            writes("/kafka/brokers/*/config:*", KAFKA_CONFIG_MANAGE),
            writes("/kafka/groups/*:delete*", KAFKA_GROUPS_DELETE),
            writes("/kafka/replication:elect*", KAFKA_PREFERRED_ELECTION),
            writes("/kafka/topics/*/partitions/*:reassign*", KAFKA_REASSIGNMENT),
            writes("/kafka/reassignments:*", KAFKA_REASSIGNMENT),
            writes("/rr/expectations/**", REQUEST_REPLY),
            writes("/sql/index/**", SQL_INDEX));

    private static Route writes(String path, String feature) {
        return new Route(WRITES, PathPatternParser.defaultInstance.parse(PREFIX + path), feature);
    }

    private ClusterFeatureRoutes() {}

    /** The feature the request acts through, when the table knows it. */
    static Optional<String> featureOf(String method, String path) {
        PathContainer container = PathContainer.parsePath(path);
        HttpMethod http = HttpMethod.valueOf(method);
        return ROUTES.stream()
                .filter(r -> r.methods().contains(http) && r.pattern().matches(container))
                .map(Route::feature)
                .findFirst();
    }
}
