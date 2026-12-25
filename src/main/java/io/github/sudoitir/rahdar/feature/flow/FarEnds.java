package io.github.sudoitir.rahdar.feature.flow;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.util.UriUtils;

/**
 * Which registered cluster stands at the other end of a link. A wrong answer is worse than none: only an address that
 * names one cluster and no other counts, by host and port as they are written. A host with another port may be another
 * broker. A loopback address on a port the link's own cluster uses means the broker the link runs on, and so
 * does a federation link's address without a host.
 */
final class FarEnds {

    /** An address a cluster's node takes clients at. */
    record Address(UUID clusterId, String url) {}

    /** The host in lower case, empty where the address names none, and the port. */
    private record At(String host, int port) {}

    /**
     * A link's far end as the sampler gives it: an address, then the name there after a space.
     *
     * @param at null when the address cannot be read
     * @param vhost the virtual host the address names, else the one its kind of link takes
     * @param name the queue or exchange at the far end; empty when the link names none
     */
    record FarEnd(At at, String vhost, String name) {}

    private static final Map<String, Integer> PORTS = Map.of("amqp", 5672, "amqps", 5671);

    private static final Pattern AUTHORITY = Pattern.compile("(?<host>[\\w.-]+|\\[[^\\]]+])(:(?<port>\\d{1,5}))?");

    private final Map<At, Set<UUID>> clusters = new HashMap<>();
    private final Map<UUID, Set<Integer>> ports = new HashMap<>();

    FarEnds(Collection<Address> addresses) {
        for (Address a : addresses) {
            at(a.url()).ifPresent(at -> {
                ports.computeIfAbsent(a.clusterId(), k -> new HashSet<>()).add(at.port());
                if (!loopback(at.host())) {
                    clusters.computeIfAbsent(at, k -> new HashSet<>()).add(a.clusterId());
                }
            });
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
                at(address).orElse(null), vhost(address, defaultVhost), space < 0 ? "" : end.substring(space + 1)));
    }

    private static String vhost(String address, String defaultVhost) {
        String plain = withoutQuery(address);
        int path = plain.indexOf('/', plain.indexOf("://") + 3);
        return path < 0 ? defaultVhost : UriUtils.decode(plain.substring(path + 1), StandardCharsets.UTF_8);
    }

    private static String withoutQuery(String address) {
        int query = address.indexOf('?');
        return query < 0 ? address : address.substring(0, query);
    }

    /**
     * The one registered cluster at {@code end}, or empty when none or more than one is.
     *
     * @param own the cluster the link runs on
     * @param hostless whether an address without a host means that cluster. A shovel to its own broker is given by
     *     name instead, so one without a host has lost it.
     */
    Optional<UUID> cluster(FarEnd end, UUID own, boolean hostless) {
        At at = end.at();
        if (at == null) {
            return Optional.empty();
        }
        if (at.host().isEmpty()) {
            return hostless ? Optional.of(own) : Optional.empty();
        }
        if (loopback(at.host()) && ports.getOrDefault(own, Set.of()).contains(at.port())) {
            return Optional.of(own);
        }
        Set<UUID> found = clusters.getOrDefault(at, Set.of());
        return found.size() == 1 ? Optional.of(found.iterator().next()) : Optional.empty();
    }

    /** Empty for an address without a port that is known, or that cannot be read. */
    private static Optional<At> at(String url) {
        int from = url.indexOf("://");
        String rest = from < 0 ? "" : withoutQuery(url).substring(from + 3);
        if (from >= 0 && (rest.isEmpty() || rest.startsWith("/"))) {
            return Optional.of(new At("", 0));
        }
        if (from < 0) {
            return Optional.empty();
        }
        int path = rest.indexOf('/');
        String authority = path < 0 ? rest : rest.substring(0, path);
        // Not read as a URI, which knows no host such as rabbit_us.
        Matcher read = AUTHORITY.matcher(authority.substring(authority.lastIndexOf('@') + 1));
        if (!read.matches()) {
            return Optional.empty();
        }
        String host = read.group("host").toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        int port = read.group("port") != null
                ? Integer.parseInt(read.group("port"))
                : PORTS.getOrDefault(url.substring(0, from).toLowerCase(Locale.ROOT), -1);
        return port < 0 ? Optional.empty() : literal(host).map(h -> new At(h, port));
    }

    /** One way to write an IPv6 address, which has many; any other host as it is. */
    private static Optional<String> literal(String host) {
        if (!host.startsWith("[")) {
            return Optional.of(host);
        }
        try {
            InetAddress address = InetAddress.ofLiteral(host.substring(1, host.length() - 1));
            return Optional.of(
                    address.isLoopbackAddress() || address.isAnyLocalAddress()
                            ? "localhost"
                            : address.getHostAddress());
        } catch (IllegalArgumentException _) {
            return Optional.empty();
        }
    }

    private static boolean loopback(String host) {
        return host.equals("localhost")
                || host.endsWith(".localhost")
                || host.startsWith("127.")
                || host.equals("0.0.0.0");
    }
}
