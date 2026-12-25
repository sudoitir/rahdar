package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Which broker addresses Rahdar may connect to (ADR-0262). A host is resolved and refused when any address it
 * resolves to is link-local (169.254.0.0/16, fe80::/10, an IPv4-mapped form included) or unspecified (0.0.0.0, ::),
 * unless an allowed range covers it, or lies in a denied range, or when the host matches a denied pattern. Private
 * ranges stay allowed: that is where most brokers live. The three lists are installation settings.
 *
 * <p>The address is resolved on every check, never cached here. A broker driver resolves again when it connects, so
 * for one of those a name that rebinds narrows the window rather than closing it. A client that takes its addresses from
 * {@link #addressesToDial} has no such window.
 */
@Component
public class EndpointPolicy {

    public static final String DENY_CIDRS = "broker.endpoints.deny-cidrs";
    public static final String ALLOW_CIDRS = "broker.endpoints.allow-cidrs";
    public static final String DENY_HOSTS = "broker.endpoints.deny-hosts";

    public static final String RULE_LINK_LOCAL = "link-local";
    public static final String RULE_UNSPECIFIED = "unspecified";
    public static final String RULE_DENIED_RANGE = "denied-range";
    public static final String RULE_DENIED_HOST = "denied-host";
    public static final String RULE_UNPARSEABLE = "unparseable";
    public static final String RULE_UNRESOLVABLE = "unresolvable";

    /** The scheme before a composite's bracket, such as {@code failover:}. */
    private static final Pattern COMPOSITE_SCHEME = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*:");

    /** A host name with a character a URI host forbids (an underscore, as docker names have), and an optional port. */
    private static final Pattern PLAIN_AUTHORITY = Pattern.compile("([A-Za-z0-9_.-]+)(?::\\d+)?");

    /** The lists as configured. */
    public record Rules(List<String> denyCidrs, List<String> allowCidrs, List<String> denyHosts) {}

    /** How a host name becomes addresses; replaceable so a test can make a name rebind. */
    @FunctionalInterface
    public interface Resolver {
        List<InetAddress> resolve(String host) throws UnknownHostException;
    }

    /** Why an address was refused: which rule, and the host and address it was refused for. */
    public record Refusal(String rule, String host, String address, String reason) {}

    private final Supplier<Rules> rules;
    private final Resolver resolver;

    public EndpointPolicy(SettingsService settings) {
        this(settings, EndpointPolicy::resolveWithDns);
    }

    /** The installation's lists, resolving names through DNS unless the context provides a {@link Resolver}. */
    @Autowired
    public EndpointPolicy(SettingsService settings, ObjectProvider<Resolver> resolver) {
        this(settings, resolver.getIfAvailable(() -> EndpointPolicy::resolveWithDns));
    }

    private static List<InetAddress> resolveWithDns(String host) throws UnknownHostException {
        return Arrays.asList(InetAddress.getAllByName(host));
    }

    /** The installation's lists, with another way to resolve a name. */
    public EndpointPolicy(SettingsService settings, Resolver resolver) {
        this(
                () -> new Rules(
                        list(settings.value(DENY_CIDRS)),
                        list(settings.value(ALLOW_CIDRS)),
                        list(settings.value(DENY_HOSTS))),
                resolver);
    }

    public EndpointPolicy(Supplier<Rules> rules, Resolver resolver) {
        this.rules = rules;
        this.resolver = resolver;
    }

    /** The lists as they are now, to compare with those a connection was made under. */
    public Rules rules() {
        return rules.get();
    }

    /** Refuses an endpoint: an exception naming the field and the rule, or nothing when it is allowed. */
    public void require(String field, String endpoint) {
        inspect(endpoint).ifPresent(refusal -> {
            throw new EndpointRefusedException(field, refusal);
        });
    }

    /**
     * {@link #require} for an address Rahdar is about to dial or that a broker advertised, rather than one an
     * operator typed. A host that does not resolve here is let through: nothing can be dialled at it, and a broker
     * may advertise a name only its own network resolves. Every other rule applies.
     */
    public void requireAtConnect(String field, String endpoint) {
        inspect(endpoint, false).ifPresent(refusal -> {
            throw new EndpointRefusedException(field, refusal);
        });
    }

    /**
     * Checks a URL ({@code http://host:8161/path}, {@code failover:(tcp://a:1,tcp://b:2)}), or a {@code host:port}
     * or bare host. Every host in it is checked; the first refusal is returned. An address that cannot be read, and a
     * host that does not resolve, are refused too: an address Rahdar cannot place is not one it may connect to.
     */
    public Optional<Refusal> inspect(String endpoint) {
        return inspect(endpoint, true);
    }

    /** {@link #inspect}, letting an unresolvable host through when {@code refuseUnresolvable} is false. */
    public Optional<Refusal> inspect(String endpoint, boolean refuseUnresolvable) {
        if (endpoint == null || endpoint.isBlank()) {
            return Optional.empty();
        }
        Rules current = rules.get();
        List<String> hosts;
        try {
            hosts = hostsOf(endpoint);
        } catch (IllegalArgumentException e) {
            return Optional.of(new Refusal(
                    RULE_UNPARSEABLE,
                    null,
                    null,
                    e.getMessage() + " Rahdar does not connect to an address it cannot read."));
        }
        for (String host : hosts) {
            Optional<Refusal> refusal = inspectHost(host, current, refuseUnresolvable);
            if (refusal.isPresent()) {
                return refusal;
            }
        }
        return Optional.empty();
    }

    /**
     * The addresses of a host, resolved once and all of them allowed, for a client that dials exactly these.
     *
     * @throws EndpointRefusedException when the policy refuses the host or any of its addresses
     */
    public List<InetAddress> addressesToDial(String field, String host) throws UnknownHostException {
        Rules current = rules.get();
        Optional<Refusal> denied = deniedHost(host, current);
        if (denied.isPresent()) {
            throw new EndpointRefusedException(field, denied.get());
        }
        List<InetAddress> addresses = resolver.resolve(host);
        Optional<Refusal> refused = refusedAddress(host, addresses, current);
        if (refused.isPresent()) {
            throw new EndpointRefusedException(field, refused.get());
        }
        return addresses;
    }

    private Optional<Refusal> inspectHost(String host, Rules current, boolean refuseUnresolvable) {
        Optional<Refusal> denied = deniedHost(host, current);
        if (denied.isPresent()) {
            return denied;
        }
        try {
            return refusedAddress(host, resolver.resolve(host), current);
        } catch (UnknownHostException e) {
            if (!refuseUnresolvable) {
                return Optional.empty();
            }
            return Optional.of(new Refusal(
                    RULE_UNRESOLVABLE,
                    host,
                    null,
                    "The host " + host + " does not resolve, so Rahdar cannot tell where it would connect."));
        }
    }

    private static Optional<Refusal> deniedHost(String host, Rules current) {
        for (String pattern : current.denyHosts()) {
            if (globMatches(pattern, host)) {
                return Optional.of(new Refusal(
                        RULE_DENIED_HOST,
                        host,
                        null,
                        "The host " + host + " matches the denied pattern " + pattern + "."));
            }
        }
        return Optional.empty();
    }

    private static Optional<Refusal> refusedAddress(String host, List<InetAddress> addresses, Rules current) {
        for (InetAddress address : addresses) {
            byte[] bytes = normalised(address);
            String shown = address.getHostAddress();
            for (String cidr : current.denyCidrs()) {
                if (covers(cidr, bytes)) {
                    return Optional.of(new Refusal(
                            RULE_DENIED_RANGE,
                            host,
                            shown,
                            "The address " + shown + " of " + host + " is in the denied range " + cidr + "."));
                }
            }
            String rule = specialRule(bytes);
            if (rule != null && current.allowCidrs().stream().noneMatch(cidr -> covers(cidr, bytes))) {
                return Optional.of(new Refusal(
                        rule,
                        host,
                        shown,
                        "The address " + shown + " of " + host + " is "
                                + (RULE_LINK_LOCAL.equals(rule) ? "link-local" : "unspecified")
                                + ", which Rahdar does not connect to unless an allowed range covers it."));
            }
        }
        return Optional.empty();
    }

    /**
     * The hosts an endpoint text names: a URL, a {@code host:port}, or a composite such as
     * {@code failover:(tcp://a:1,tcp://b:2)?x=y}, whose URLs are each taken in turn.
     *
     * @throws IllegalArgumentException when an endpoint has no host that can be read
     */
    static List<String> hostsOf(String endpoint) {
        String text = endpoint.trim();
        // Only a whole composite is taken apart: a bracket in a path, a query or user info is part of one URL, whose
        // own host is the one a client dials.
        Optional<String> members = compositeMembers(text);
        List<String> parts = new ArrayList<>();
        if (members.isPresent()) {
            parts.addAll(Arrays.asList(members.get().split(",")));
        } else {
            parts.add(text);
        }
        List<String> hosts = new ArrayList<>();
        for (String part : parts) {
            hosts.add(hostOf(part.trim()));
        }
        return hosts;
    }

    /**
     * The members of a composite address, {@code failover:(tcp://a:1,tcp://b:2)?x=y} or {@code (tcp://a:1,tcp://b:2)}:
     * the text runs from the first bracket, which only a scheme may precede, to the last, which only a query may follow.
     * Anything else is one address. Read without a pattern that could backtrack on what an operator types.
     */
    static Optional<String> compositeMembers(String text) {
        int open = text.indexOf('(');
        int close = text.lastIndexOf(')');
        if (open < 0 || close < open) {
            return Optional.empty();
        }
        String scheme = text.substring(0, open);
        String rest = text.substring(close + 1);
        boolean schemeOk = scheme.isEmpty() || COMPOSITE_SCHEME.matcher(scheme).matches();
        boolean restOk = rest.isEmpty() || rest.charAt(0) == '?';
        return schemeOk && restOk ? Optional.of(text.substring(open + 1, close)) : Optional.empty();
    }

    private static String hostOf(String endpoint) {
        String url = endpoint.contains("://") ? endpoint : "tcp://" + endpoint;
        try {
            URI uri = new URI(url);
            String host = uri.getHost();
            if (host == null && uri.getRawAuthority() != null) {
                Matcher plain = PLAIN_AUTHORITY.matcher(uri.getRawAuthority());
                host = plain.matches() ? plain.group(1) : null;
            }
            if (host == null || host.isBlank()) {
                throw new IllegalArgumentException(
                        "'" + AddressSecrets.withoutSecrets(endpoint) + "' has no host that can be read.");
            }
            return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(
                    "'" + AddressSecrets.withoutSecrets(endpoint) + "' is not an address that can be read.", e);
        }
    }

    private static String specialRule(byte[] a) {
        if (a.length == 4) {
            if (a[0] == (byte) 169 && a[1] == (byte) 254) {
                return RULE_LINK_LOCAL;
            }
            return a[0] == 0 && a[1] == 0 && a[2] == 0 && a[3] == 0 ? RULE_UNSPECIFIED : null;
        }
        if ((a[0] & 0xff) == 0xfe && (a[1] & 0xc0) == 0x80) {
            return RULE_LINK_LOCAL;
        }
        for (byte b : a) {
            if (b != 0) {
                return null;
            }
        }
        return RULE_UNSPECIFIED;
    }

    /** The address bytes, an IPv4-mapped IPv6 address as its four IPv4 bytes. */
    private static byte[] normalised(InetAddress address) {
        byte[] a = address.getAddress();
        if (a.length == 16) {
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                mapped &= a[i] == 0;
            }
            if (mapped && a[10] == (byte) 0xff && a[11] == (byte) 0xff) {
                return Arrays.copyOfRange(a, 12, 16);
            }
        }
        return a;
    }

    private static boolean covers(String cidr, byte[] address) {
        byte[] network = networkOf(cidr);
        if (network.length != address.length) {
            return false;
        }
        int bits = prefixOf(cidr);
        for (int i = 0; i < bits; i++) {
            int mask = 0x80 >> (i % 8);
            if ((network[i / 8] & mask) != (address[i / 8] & mask)) {
                return false;
            }
        }
        return true;
    }

    private static byte[] networkOf(String cidr) {
        String text = cidr.trim();
        int slash = text.indexOf('/');
        try {
            return normalised(InetAddress.getByName(slash < 0 ? text : text.substring(0, slash)));
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("'" + cidr + "' is not an address range.", e);
        }
    }

    private static int prefixOf(String cidr) {
        String text = cidr.trim();
        int slash = text.indexOf('/');
        int length = networkOf(text).length * 8;
        if (slash < 0) {
            return length;
        }
        try {
            int bits = Integer.parseInt(text.substring(slash + 1).trim());
            // An IPv4-mapped range written in IPv6 form counts its prefix from the IPv6 start.
            boolean mappedV6 = text.substring(0, slash).contains(":") && length == 32;
            int effective = mappedV6 ? bits - 96 : bits;
            if (effective < 0 || effective > length) {
                throw new IllegalArgumentException("'" + cidr + "' has a prefix length out of range.");
            }
            return effective;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("'" + cidr + "' is not an address range.", e);
        }
    }

    /** Rejects a list of ranges ({@code 10.0.0.0/8}, a bare address) when any entry is not one. */
    public static void requireRanges(String value) {
        list(value).forEach(cidr -> prefixOf(cidr));
    }

    /** Rejects a list of host patterns when any entry is not a host or a glob of one. */
    public static void requireHostPatterns(String value) {
        for (String pattern : list(value)) {
            if (!pattern.matches("[A-Za-z0-9*?._-]+")) {
                throw new IllegalArgumentException(
                        "'" + pattern + "' is not a host pattern: use letters, digits, dots, dashes and * or ?.");
            }
        }
    }

    private static boolean globMatches(String pattern, String host) {
        String regex = Pattern.quote(pattern.toLowerCase(Locale.ROOT))
                .replace("*", "\\E.*\\Q")
                .replace("?", "\\E.\\Q");
        return host.toLowerCase(Locale.ROOT).matches(regex);
    }

    private static List<String> list(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
