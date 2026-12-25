package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut;
import java.net.InetAddress;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@link DestinationPolicy} for many addresses at once: each host is looked up once, side by side and within a time
 * limit. A host without an answer by then is taken as one that does not resolve, and {@link #unanswered} says so.
 */
class LookedUpDestinations extends DestinationPolicy {

    private static final int SIDE_BY_SIDE = 8;

    private final Map<String, InetAddress[]> found = new HashMap<>();

    LookedUpDestinations(DestinationPolicy lookup, Collection<String> hosts, Duration within) {
        BoundedFanOut.run(
                        List.copyOf(hosts),
                        SIDE_BY_SIDE,
                        within,
                        new BoundedFanOut.Token(),
                        (host, _) -> lookup.resolve(host))
                .stream()
                .filter(BoundedFanOut.Outcome::done)
                .forEach(host -> found.put(host.item(), host.value()));
    }

    /** Whether the time was over before the host's addresses were known. */
    boolean unanswered(String host) {
        return !found.containsKey(host);
    }

    @Override
    InetAddress[] resolve(String host) {
        return found.getOrDefault(host, new InetAddress[0]);
    }
}
