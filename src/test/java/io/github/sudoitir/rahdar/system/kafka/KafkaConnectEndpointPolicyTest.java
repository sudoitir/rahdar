package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.openbroker.BrokerDrivers;
import io.github.sudoitir.openbroker.kafka.KafkaOptions;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy.Rules;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The Connect URL goes through the same endpoint policy as the registry URL, as SystemRegistration applies it. */
class KafkaConnectEndpointPolicyTest {

    private final KafkaRegistrar registrar = new KafkaRegistrar(
            mock(BrokerGateway.class),
            BrokerDrivers.load(),
            mock(KafkaConnectionRepository.class),
            mock(ConnectionSettingsSource.class),
            host -> true,
            mock(KafkaRegistrySecrets.class),
            mock(KafkaConnectSecrets.class),
            mock(KafkaOAuthSecrets.class),
            mock(KafkaOAuthTokens.class));

    private static EndpointPolicy policy(Rules rules) {
        return new EndpointPolicy(() -> rules, host -> List.of(InetAddress.getByName(host)));
    }

    private Map<String, String> endpointsOf(String connectUrl) {
        return registrar.endpoints(new KafkaConnection(
                KafkaModule.SYSTEM,
                List.of("k1:9092"),
                KafkaOptions.PLAINTEXT,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                connectUrl,
                null));
    }

    private static void require(EndpointPolicy policy, Map<String, String> endpoints) {
        policy.require("connectUrl", endpoints.get("connectUrl"));
    }

    @Test
    void theCloudMetadataAddressIsRefusedByDefault() {
        EndpointPolicy policy = policy(new Rules(List.of(), List.of(), List.of()));

        assertThatThrownBy(() -> require(policy, endpointsOf("http://169.254.169.254/latest/meta-data")))
                .isInstanceOf(EndpointRefusedException.class)
                .hasFieldOrPropertyWithValue("field", "connectUrl");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1:8083", "http://10.1.2.3:8083"})
    void aLoopbackOrPrivateAddressTheInstallationDeniesIsRefused(String url) {
        EndpointPolicy policy = policy(new Rules(List.of("127.0.0.0/8", "10.0.0.0/8"), List.of(), List.of()));

        assertThatThrownBy(() -> require(policy, endpointsOf(url)))
                .isInstanceOf(EndpointRefusedException.class)
                .hasFieldOrPropertyWithValue("field", "connectUrl");
    }

    @Test
    void anAddressOffTheDenyListAndAnAllowedLinkLocalRangeAreAccepted() {
        EndpointPolicy policy = policy(new Rules(List.of("10.0.0.0/8"), List.of("169.254.10.0/24"), List.of()));

        assertThatCode(() -> require(policy, endpointsOf("https://192.0.2.10:8083")))
                .doesNotThrowAnyException();
        assertThatCode(() -> require(policy, endpointsOf("http://169.254.10.5:8083")))
                .doesNotThrowAnyException();
    }

    @Test
    void aUrlWithAnAccountNeverReachesThePolicyBecauseValidationRefusesIt() {
        assertThatThrownBy(() -> KafkaRegistrar.validated(new KafkaConnection(
                        KafkaModule.SYSTEM,
                        List.of("k1:9092"),
                        KafkaOptions.PLAINTEXT,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        "http://user:hunter2@192.0.2.10:8083",
                        null)))
                .hasMessageContaining("must not contain an account")
                .hasMessageNotContaining("hunter2");
        assertThat(endpointsOf(null)).doesNotContainKey("connectUrl");
    }
}
