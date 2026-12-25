package io.github.sudoitir.rahdar.feature.identityoidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;

/** A code is good for one use, so it is sent once whatever the provider answers. */
class OidcTokenClientTest {

    private final AtomicInteger asked = new AtomicInteger();
    private HttpServer provider;
    private int status;
    private String body;

    @BeforeEach
    void start() throws Exception {
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/token", exchange -> {
            try (exchange) {
                asked.incrementAndGet();
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.getResponseHeaders().add("Retry-After", "0");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        provider.start();
    }

    @AfterEach
    void stop() {
        provider.stop(0);
    }

    @Test
    void aCodeIsExchangedForATokenAndNeverSentTwice() {
        status = 200;
        body = "{\"access_token\":\"t\",\"token_type\":\"Bearer\",\"expires_in\":60}";
        assertThat(OidcIdentity.tokenClient()
                        .getTokenResponse(request())
                        .getAccessToken()
                        .getTokenValue())
                .isEqualTo("t");

        asked.set(0);
        status = 503;
        body = "{\"error\":\"temporarily_unavailable\"}";
        assertThatThrownBy(() -> OidcIdentity.tokenClient().getTokenResponse(request()))
                .isInstanceOf(OAuth2AuthorizationException.class)
                .hasMessageContaining("temporarily_unavailable");
        assertThat(asked).hasValue(1);
    }

    private OAuth2AuthorizationCodeGrantRequest request() {
        String here = "http://127.0.0.1:" + provider.getAddress().getPort();
        ClientRegistration client = ClientRegistration.withRegistrationId("idp")
                .clientId("rahdar")
                .clientSecret("secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://rahdar.test/back")
                .authorizationUri(here + "/authorize")
                .tokenUri(here + "/token")
                .build();
        return new OAuth2AuthorizationCodeGrantRequest(
                client,
                new OAuth2AuthorizationExchange(
                        OAuth2AuthorizationRequest.authorizationCode()
                                .clientId("rahdar")
                                .authorizationUri(here + "/authorize")
                                .redirectUri("http://rahdar.test/back")
                                .state("s")
                                .build(),
                        OAuth2AuthorizationResponse.success("code")
                                .redirectUri("http://rahdar.test/back")
                                .state("s")
                                .build()));
    }
}
