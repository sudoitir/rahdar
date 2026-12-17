package io.github.sudoitir.rahdar.support;

import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Tests register clusters at example host names (a:8161, kafka-1:9092) that resolve nowhere. The endpoint policy
 * refuses a host it cannot resolve, so here a name that does not resolve is placed at a private address and every other
 * rule of the policy still applies: a literal link-local address, a denied range or a denied host is refused as in
 * production.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ExampleHostsConfig {

    static final InetAddress EXAMPLE_HOST = exampleHost();

    @Bean
    @Primary
    EndpointPolicy exampleHostsEndpointPolicy(SettingsService settings) {
        return new EndpointPolicy(settings, ExampleHostsConfig::resolve);
    }

    private static List<InetAddress> resolve(String host) {
        try {
            return Arrays.asList(InetAddress.getAllByName(host));
        } catch (UnknownHostException e) {
            return List.of(EXAMPLE_HOST);
        }
    }

    private static InetAddress exampleHost() {
        try {
            return InetAddress.getByAddress(new byte[] {10, (byte) 255, 0, 1});
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
