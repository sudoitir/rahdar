package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.net.InetAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Which addresses audit records are sent to (ADR-0307). Private ones are allowed, because security tools stand there.
 * Refused are loopback, link-local, multicast and unspecified addresses, and the metadata services of clouds
 * that have another address. An IPv4 address inside an IPv6 one counts as what it is.
 *
 * <p>The bytes are looked at, not the class: {@link InetAddress} says nothing about an embedded address.
 */
@Component
public class DestinationAddresses {

    private static final HexFormat HEX = HexFormat.of();

    /** 100.100.100.200 and 192.0.0.192. */
    private static final Set<String> METADATA_V4 = Set.of("646464c8", "c00000c0");

    /** fd00:ec2::254. */
    private static final String METADATA_V6 = "fd000ec2000000000000000000000254";

    /**
     * Prefixes that an IPv4 address follows: IPv4-compatible, IPv4-mapped, IPv4-translated and NAT64. The first has the
     * unspecified and the loopback address in it too.
     */
    private static final Set<String> BEFORE_V4 = Set.of(
            "000000000000000000000000",
            "00000000000000000000ffff",
            "0000000000000000ffff0000",
            "0064ff9b0000000000000000");

    void require(InetAddress address) throws AddressRefusedException {
        if (refuses(address)) {
            throw new AddressRefusedException();
        }
    }

    /**
     * Refuses a host that has such an address now. One that has no address is let through: what counts is the address at
     * the time of each connection.
     *
     * @throws IllegalArgumentException naming {@code field}
     */
    public void requireAllowed(String field, String host) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException _) {
            return;
        }
        if (Arrays.stream(addresses).anyMatch(this::refuses)) {
            throw new IllegalArgumentException(field + ": " + AddressRefusedException.MESSAGE);
        }
    }

    /**
     * Why nothing would arrive at this address although it can be reached from this machine; empty when nothing is known
     * against it. It connects to nothing.
     */
    public Optional<String> hindrance(URI address) {
        try {
            requireAllowed("address", address.getHost());
        } catch (IllegalArgumentException _) {
            return Optional.of(AddressRefusedException.MESSAGE);
        }
        ProxySelector proxies = ProxySelector.getDefault();
        boolean proxied = proxies != null
                && proxies.select(address).stream().anyMatch(proxy -> proxy.type() != Proxy.Type.DIRECT);
        return proxied
                ? Optional.of("A proxy is configured for this host, and audit records are sent without one, because the"
                        + " address behind a proxy cannot be checked.")
                : Optional.empty();
    }

    protected boolean refuses(InetAddress address) {
        byte[] a = address.getAddress();
        return a.length == 4 ? refusesV4(a) : refusesV6(a);
    }

    private static boolean refusesV4(byte[] a) {
        int first = a[0] & 0xff;
        return first == 0
                || first == 127
                || first == 169 && (a[1] & 0xff) == 254
                || first >= 224 && first < 240
                || a[0] == -1 && a[1] == -1 && a[2] == -1 && a[3] == -1
                || METADATA_V4.contains(HEX.formatHex(a));
    }

    private static boolean refusesV6(byte[] a) {
        String hex = HEX.formatHex(a);
        if (BEFORE_V4.contains(hex.substring(0, 24)) || isIsatap(hex)) {
            return refusesV4(Arrays.copyOfRange(a, 12, 16));
        }
        if (hex.startsWith("2002")) {
            return refusesV4(Arrays.copyOfRange(a, 2, 6)); // 6to4
        }
        return hex.startsWith("20010000") // Teredo, which hides an IPv4 address
                || hex.startsWith("0064ff9b0001") // local NAT64, where the network decides where the IPv4 address is
                || hex.startsWith("ff")
                || (a[0] & 0xff) == 0xfe && (a[1] & 0xc0) == 0x80
                || METADATA_V6.equals(hex);
    }

    private static boolean isIsatap(String hex) {
        String identifier = hex.substring(16, 24);
        return "00005efe".equals(identifier) || "02005efe".equals(identifier);
    }
}
