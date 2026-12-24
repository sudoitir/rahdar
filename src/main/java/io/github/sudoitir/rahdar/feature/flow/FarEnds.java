package io.github.sudoitir.rahdar.feature.flow;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.util.UriUtils;

/**
 * Which registered cluster stands at the other end of a link. A wrong answer is worse than none: only an address that
 * names one cluster and no other counts, by host and port as they are written. A host with another port may be another
 * broker, and a loopback address means the machine it is read on.
 */
final class FarEnds {

    /** An address a cluster's node takes clients at. */
    record Address(UUID clusterId, String url) {}

    /**
     * A link's far end as the sampler gives it: an address, then the name there after a space.
     *
     * @param vhost the virtual host the address names, else the one its kind of link takes
     * @param name the queue or exchange at the far end; empty when the link names none
     */
    record FarEnd(String hostAndPort, String vhost, String name) {}

    private static final Map<String, Integer> PORTS = Map.of("amqp", 5672, "amqps", 5671);

    private final Map<String, Set<UUID>> clusters = new HashMap<>();

    FarEnds(Collection<Address> addresses) {
        for (Address a : addresses) {
            hostAndPort(a.url())
                    .ifPresent(at ->
                            clusters.computeIfAbsent(at, k -> new HashSet<>()).add(a.clusterId()));
        }
    }

    /**
     * The far end that {@code end} describes, or empty when it is a name on the link's own cluster.
     *
     * @param defaultVhost the virtual host of an address that names none
     */
    static Optional<FarEnd> read(String end, String defaultVhost) {
        if (end == null) {
            return Optional.empty();
        }
        int space = end.indexOf(' ');
        String address = space < 0 ? end : end.substring(0, space);
        if (!address.contains("://")) {
            return Optional.empty();
        }
        return Optional.of(new FarEnd(
                hostAndPort(address).orElse(""),
                vhost(address, defaultVhost),
                space < 0 ? "" : end.substring(space + 1)));
    }

    private static String vhost(String address, String defaultVhost) {
        int path = address.indexOf('/', address.indexOf("://") + 3);
        return path < 0 ? defaultVhost : UriUtils.decode(address.substring(path + 1), StandardCharsets.UTF_8);
    }

    /** The one registered cluster at {@code end}, or empty when none or more than one is. */
    Optional<UUID> cluster(FarEnd end) {
        Set<UUID> found = clusters.getOrDefault(end.hostAndPort(), Set.of());
        return found.size() == 1 ? Optional.of(found.iterator().next()) : Optional.empty();
    }

    /** {@code host:port} in lower case; empty without a host or a port, and for a loopback or wildcard address. */
    private static Optional<String> hostAndPort(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException _) {
            return Optional.empty();
        }
        if (uri.getHost() == null || uri.getScheme() == null) {
            return Optional.empty();
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        int port = uri.getPort() >= 0
                ? uri.getPort()
                : PORTS.getOrDefault(uri.getScheme().toLowerCase(Locale.ROOT), -1);
        return port < 0 || local(host) ? Optional.empty() : Optional.of(host + ":" + port);
    }

    private static boolean local(String host) {
        return host.equals("localhost")
                || host.endsWith(".localhost")
                || host.startsWith("127.")
                || host.equals("0.0.0.0")
                || host.equals("[::1]")
                || host.equals("[::]");
    }
}
