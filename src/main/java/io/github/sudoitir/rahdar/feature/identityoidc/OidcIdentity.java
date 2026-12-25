package io.github.sudoitir.rahdar.feature.identityoidc;

import io.github.sudoitir.rahdar.kernel.security.IdentityProviders;
import io.github.sudoitir.rahdar.kernel.security.RedirectIdentityProvider;
import java.util.List;
import java.util.stream.StreamSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * One redirect provider per configured OpenID Connect client registration (ADR-0040). Opt-in:
 * with no {@code spring.security.oauth2.client.registration.*}, Boot creates no repository, so
 * there are no providers and nothing is added to the security chain.
 */
@Component
@RequiredArgsConstructor
class OidcIdentity implements IdentityProviders {

    private final ObjectProvider<ClientRegistrationRepository> registrations;
    private final OidcAuthenticationSuccessHandler successHandler;
    private final OidcStepUp stepUp;

    record Registration(String id, String label, String startPath) implements RedirectIdentityProvider {}

    /**
     * {@link ClientRegistrationRepository} has no listing method, so registrations are only
     * discoverable when the instance is also {@link Iterable} — true of Boot's
     * {@code InMemoryClientRegistrationRepository}, the only kind this application creates.
     */
    @Override
    public List<Registration> providers() {
        if (!(registrations.getIfAvailable() instanceof Iterable<?> all)) {
            return List.of();
        }
        return StreamSupport.stream(all.spliterator(), false)
                .map(ClientRegistration.class::cast)
                .map(r -> new Registration(
                        r.getRegistrationId(), r.getClientName(), "/oauth2/authorization/" + r.getRegistrationId()))
                .toList();
    }

    @Override
    public void configure(HttpSecurity http) throws Exception {
        ClientRegistrationRepository repository = registrations.getIfAvailable();
        if (repository != null) {
            http.oauth2Login(oauth2 -> oauth2.successHandler(successHandler)
                    .authorizationEndpoint(
                            endpoint -> endpoint.authorizationRequestResolver(stepUp.resolver(repository)))
                    .tokenEndpoint(endpoint -> endpoint.accessTokenResponseClient(tokenClient())));
        }
    }

    /**
     * Spring Security's own, on the JDK's client. Left to itself it takes any other client it finds on the class path, and
     * Apache's sends a request again after a 503, though a code can be used only once.
     */
    static RestClientAuthorizationCodeTokenResponseClient tokenClient() {
        RestClientAuthorizationCodeTokenResponseClient client = new RestClientAuthorizationCodeTokenResponseClient();
        client.setRestClient(RestClient.builder()
                .requestFactory(new JdkClientHttpRequestFactory())
                .configureMessageConverters(converters -> converters
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
                .build());
        return client;
    }
}
