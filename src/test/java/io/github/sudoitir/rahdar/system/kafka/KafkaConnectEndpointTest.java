package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.openbroker.kafka.KafkaOptions;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The Connect endpoint is checked, and handed to the driver as its two options and nothing else. */
class KafkaConnectEndpointTest {

    @Test
    void theUrlAndTheCredentialAreTheDriversOptions() {
        Map<String, String> options = new HashMap<>();

        KafkaConnectEndpoint.put(options, "https://connect.example:8083", "ops:secret");

        assertThat(options)
                .containsEntry(KafkaOptions.CONNECT_URL, "https://connect.example:8083")
                .containsEntry(KafkaOptions.CONNECT_CREDENTIALS, "ops:secret")
                .hasSize(2);
    }

    @Test
    void aBlankUrlWritesNothingAndACredentialWithoutAUrlIsDropped() {
        Map<String, String> options = new HashMap<>();

        KafkaConnectEndpoint.put(options, null, "ops:secret");
        KafkaConnectEndpoint.put(options, "  ", "ops:secret");

        assertThat(options).isEmpty();
    }

    @Test
    void aUrlWithoutACredentialWritesOnlyTheUrl() {
        Map<String, String> options = new HashMap<>();

        KafkaConnectEndpoint.put(options, "http://connect:8083", " ");

        assertThat(options).containsOnlyKeys(KafkaOptions.CONNECT_URL);
    }

    @Test
    void onlyAnHttpUrlWithoutAnAccountIsAccepted() {
        KafkaConnectEndpoint.require(null);
        KafkaConnectEndpoint.require("https://connect.example:8083/path");

        assertThatThrownBy(() -> KafkaConnectEndpoint.require("tcp://connect:8083"))
                .hasMessageContaining("http or https");
        assertThatThrownBy(() -> KafkaConnectEndpoint.require("http://user:hunter2@connect:8083"))
                .hasMessageContaining("must not contain an account")
                .hasMessageNotContaining("hunter2");
    }
}
