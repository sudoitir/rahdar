package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.Objects;

/**
 * How a client signs in. A client certificate is not one of these: it comes with {@link HttpSpec#certificate}. No
 * {@code toString} shows a secret.
 */
@PluginApi
public sealed interface OutboundAuth {

    @PluginApi
    record None() implements OutboundAuth {}

    @PluginApi
    record Basic(String username, String password) implements OutboundAuth {
        public Basic {
            Objects.requireNonNull(username, "username");
            Objects.requireNonNull(password, "password");
        }

        @Override
        public String toString() {
            return "Basic[username=" + username + ", password=" + SecretRedactor.MASK + "]";
        }
    }

    @PluginApi
    record Bearer(String token) implements OutboundAuth {
        public Bearer {
            Objects.requireNonNull(token, "token");
        }

        @Override
        public String toString() {
            return "Bearer[token=" + SecretRedactor.MASK + "]";
        }
    }

    /** A key in a header of its own, such as {@code X-Api-Key}. */
    @PluginApi
    record ApiKey(String header, String value) implements OutboundAuth {
        public ApiKey {
            Objects.requireNonNull(header, "header");
            Objects.requireNonNull(value, "value");
        }

        @Override
        public String toString() {
            return "ApiKey[header=" + header + ", value=" + SecretRedactor.MASK + "]";
        }
    }

    /**
     * OAuth 2.0 client credentials (RFC 6749, section 4.4). The token is fetched when it is needed and again before it
     * ends.
     *
     * @param scope the scopes asked for, separated by spaces, or null
     * @param certificate the name of the certificate the token endpoint is trusted by, or null for the usual authorities
     */
    @PluginApi
    record ClientCredentials(String tokenUrl, String clientId, String clientSecret, String scope, String certificate)
            implements OutboundAuth {
        public ClientCredentials {
            Objects.requireNonNull(tokenUrl, "tokenUrl");
            Objects.requireNonNull(clientId, "clientId");
            Objects.requireNonNull(clientSecret, "clientSecret");
        }

        @Override
        public String toString() {
            return "ClientCredentials[tokenUrl=" + tokenUrl + ", clientId=" + clientId + ", clientSecret="
                    + SecretRedactor.MASK + ", scope=" + scope + ", certificate=" + certificate + "]";
        }
    }
}
