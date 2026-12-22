package io.github.sudoitir.rahdar.feature.alerting;

import java.net.URI;
import java.net.URISyntaxException;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.DefaultUriBuilderFactory;

/**
 * A {@code RestClient} for outbound notification delivery only (ADR-0036) — built
 * with the {@link HttpClientSettings} recipe, and never through the broker gateway: a call to a
 * Slack or webhook endpoint must not share the per-node broker rate limiter or a broker's TLS bundle.
 *
 * <p>A redirect is an error and is not followed. {@link DestinationPolicy} checked the channel's own address, not the
 * one a receiver names in its answer; and on 301, 302 and 303 the client would repeat the request as a GET without the
 * alert, whose 200 would then read as a delivery.
 */
@Configuration
public class NotificationHttpConfig {

    @Bean
    public RestClient notificationRestClient(AlertingProperties properties) {
        HttpClientSettings settings = HttpClientSettings.defaults()
                .withConnectTimeout(properties.connectTimeout())
                .withReadTimeout(properties.connectTimeout())
                .withRedirects(HttpRedirects.DONT_FOLLOW);
        return RestClient.builder()
                .requestFactory(ClientHttpRequestFactoryBuilder.detect().build(settings))
                .uriBuilderFactory(new AsSaved())
                .defaultStatusHandler(HttpStatusCode::is3xxRedirection, (_, response) -> {
                    throw new HttpClientErrorException(response.getStatusCode(), "The receiver redirects");
                })
                .build();
    }

    /**
     * Requests a channel's address as it was saved. The default takes it for a template and encodes its percent signs
     * again, so {@code %2F} arrived as {@code %252F} and a signed workflow address was refused.
     */
    private static final class AsSaved extends DefaultUriBuilderFactory {

        @Override
        public URI expand(String address, Object... variables) {
            try {
                return new URI(address.trim());
            } catch (URISyntaxException _) {
                // Saved before addresses were checked: encoded as it always was.
                return super.expand(address, variables);
            }
        }
    }
}
