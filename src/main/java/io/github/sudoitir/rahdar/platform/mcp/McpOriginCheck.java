package io.github.sudoitir.rahdar.platform.mcp;

import io.github.sudoitir.rahdar.kernel.core.RahdarProperties;
import io.modelcontextprotocol.server.transport.ServerTransportSecurityException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Refuses a request that a web page on another site made a browser send to {@code /mcp}. An agent sends no
 * {@code Origin}, or one with its own application's scheme; a page sends the address it came from.
 */
@Component
@RequiredArgsConstructor
class McpOriginCheck {

    private final RahdarProperties rahdar;

    void check(List<String> origins, List<String> hosts) throws ServerTransportSecurityException {
        if (origins == null) {
            return;
        }
        for (String origin : origins) {
            if (!allowed(origin, hosts)) {
                throw new ServerTransportSecurityException(
                        HttpStatus.FORBIDDEN.value(), "This address does not accept requests from other web pages.");
            }
        }
    }

    private boolean allowed(String origin, List<String> hosts) {
        URI from = parse(origin);
        if (from == null || from.getScheme() == null) {
            return false;
        }
        String scheme = from.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return true;
        }
        if (rahdar.hasPublicUrl()) {
            URI own = parse(rahdar.publicUrl());
            return own != null && scheme.equalsIgnoreCase(own.getScheme()) && sameHost(from, own);
        }
        return hosts != null
                && hosts.stream().map(h -> parse(scheme + "://" + h)).anyMatch(h -> h != null && sameHost(from, h));
    }

    private static boolean sameHost(URI a, URI b) {
        return a.getHost() != null && a.getHost().equalsIgnoreCase(b.getHost()) && port(a) == port(b);
    }

    private static int port(URI address) {
        if (address.getPort() >= 0) {
            return address.getPort();
        }
        return "https".equalsIgnoreCase(address.getScheme()) ? 443 : 80;
    }

    private static URI parse(String address) {
        try {
            return URI.create(address.strip());
        } catch (IllegalArgumentException _) {
            return null;
        }
    }
}
