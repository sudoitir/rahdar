package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.kafka.KafkaOptions;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class KafkaConnectionOptionsTest {

    private final KafkaConnectionOptions options = new KafkaConnectionOptions(
            mock(KafkaConnectionRepository.class),
            mock(ConnectionSettingsSource.class),
            mock(KafkaRegistrySecrets.class),
            mock(KafkaConnectSecrets.class),
            mock(KafkaOAuthSecrets.class),
            mock(KafkaOAuthTokens.class));

    @Test
    void theRegistryUrlIsADialledUrl() {
        ClusterSpec spec =
                new ClusterSpec(List.of(), List.of(), Map.of(KafkaOptions.REGISTRY_URL, "http://registry:8081"));

        assertThat(options.dialedUrls(spec)).containsExactly(Map.entry("registryUrl", "http://registry:8081"));
    }

    @Test
    void theConnectUrlIsADialledUrlAndItsCredentialIsNotAnUrl() {
        ClusterSpec spec = new ClusterSpec(
                List.of(),
                List.of(),
                Map.of(KafkaOptions.CONNECT_URL, "http://connect:8083", KafkaOptions.CONNECT_CREDENTIALS, "u:p"));

        assertThat(options.dialedUrls(spec)).containsExactly(Map.entry("connectUrl", "http://connect:8083"));
    }

    @Test
    void aClusterWithoutARegistryDialsNoUrl() {
        assertThat(options.dialedUrls(new ClusterSpec(List.of(), List.of(), Map.of())))
                .isEmpty();
    }
}
