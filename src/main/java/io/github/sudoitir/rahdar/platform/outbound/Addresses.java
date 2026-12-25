package io.github.sudoitir.rahdar.platform.outbound;

import java.net.URI;
import java.net.URISyntaxException;

/** Reads the addresses a client is made for. No message repeats one that may hold an account. */
final class Addresses {

    private Addresses() {}

    /** An http or https address without an account, a query or a fragment. */
    static URI base(String field, String address) {
        URI uri = http(field, address);
        if (uri.getRawQuery() != null) {
            throw new IllegalArgumentException(field + " must not contain a query.");
        }
        return uri;
    }

    static URI http(String field, String address) {
        URI uri;
        try {
            uri = new URI(address.strip());
        } catch (URISyntaxException _) {
            throw new IllegalArgumentException(field + " is not a URL.");
        }
        boolean http = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
        if (!http || (uri.getHost() == null && !isPlainHost(uri.getRawAuthority()))) {
            throw new IllegalArgumentException(field + " must be an http or https URL.");
        }
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(field + " must not contain an account or a fragment.");
        }
        return uri;
    }

    /** A URI's host has no underscore, but the names of containers do. */
    private static boolean isPlainHost(String authority) {
        return authority != null && authority.matches("[A-Za-z0-9_.-]+(:\\d{1,5})?");
    }
}
