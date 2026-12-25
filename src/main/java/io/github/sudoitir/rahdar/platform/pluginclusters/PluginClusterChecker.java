package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import io.github.sudoitir.rahdar.platform.pluginclusters.ServedKinds.Served;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Tries a connection before it is saved: is the address allowed, does the service answer, and does it take the sign-in. */
@Component
@RequiredArgsConstructor
class PluginClusterChecker {

    private static final Duration LOOK = Duration.ofSeconds(10);

    private final EndpointPolicy policy;
    private final CheckLimits limits;

    /** @param failure null when it passed; its text may be shown */
    record Outcome(ClusterStatus status, String identity, String reason, String failure) {}

    Outcome check(Served served, StoredCluster draft, Map<String, List<String>> addresses, UUID user) {
        limits.count(user); // first, as what the policy answers tells which names resolve
        addresses.forEach((field, servers) -> servers.forEach(server -> policy.require(field, server)));
        List<String> servers = addresses.values().stream()
                .flatMap(List::stream)
                .map(EnteredValues::origin)
                .distinct()
                .toList();
        CheckLimits.Attempt attempt =
                limits.begin(user, draft.kind(), servers, EnteredValues.namesItsServer(addresses));
        Outcome outcome = look(served, draft);
        if (!Reason.CREDENTIALS_REJECTED.name().equals(outcome.reason())) {
            attempt.notRefused();
        }
        return outcome;
    }

    private static Outcome look(Served served, StoredCluster draft) {
        try {
            return served.pool()
                    .once(
                            served,
                            draft,
                            LOOK,
                            (client, access) -> new Outcome(
                                    Look.at(served.code(), client, access),
                                    Look.identity(served.code(), client, access),
                                    null,
                                    null));
        } catch (Exception e) {
            return new Outcome(null, null, Failures.reason(e), Look.clip(Failures.shown(e)));
        }
    }
}
