package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.platform.outbound.OutboundAuth;

/**
 * The sign-ins that Rahdar draws, seals and applies, by the names {@code plugin.json} has for them. Their values are kept
 * with the fields of the kind, whose names have no dot.
 */
final class SignIn {

    static final String USERNAME = "auth.username";
    static final String PASSWORD = "auth.password"; // NOSONAR the name of the field, not a password
    static final String TOKEN = "auth.token";
    static final String HEADER = "auth.header";
    static final String KEY = "auth.key";
    static final String TOKEN_URL = "auth.tokenUrl";
    static final String CLIENT_ID = "auth.clientId";
    static final String CLIENT_SECRET = "auth.clientSecret"; // NOSONAR the name of the field, not a secret
    static final String SCOPE = "auth.scope";
    static final String TOKEN_CERTIFICATE = "auth.tokenCertificate";

    private SignIn() {}

    static OutboundAuth auth(String type, ClusterConfig config) {
        return switch (type) {
            // A client certificate is not sent but shown in the handshake.
            case "none", "client-certificate" -> new OutboundAuth.None();
            case "basic" -> new OutboundAuth.Basic(config.text(USERNAME), config.secret(PASSWORD));
            case "bearer" -> new OutboundAuth.Bearer(config.secret(TOKEN));
            case "api-key" -> new OutboundAuth.ApiKey(config.text(HEADER), config.secret(KEY));
            case "oauth2-client-credentials" ->
                new OutboundAuth.ClientCredentials(
                        config.text(TOKEN_URL),
                        config.text(CLIENT_ID),
                        config.secret(CLIENT_SECRET),
                        config.text(SCOPE),
                        config.text(TOKEN_CERTIFICATE));
            default -> throw new IllegalArgumentException("There is no sign-in " + type + ".");
        };
    }
}
