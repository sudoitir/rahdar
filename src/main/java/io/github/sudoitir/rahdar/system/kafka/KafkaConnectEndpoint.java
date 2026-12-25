package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.KafkaOptions;
import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import java.util.Map;

/** The Kafka Connect fields of a Kafka connection, checked and, once the driver takes them, copied onto its options. */
final class KafkaConnectEndpoint {

    private KafkaConnectEndpoint() {}

    /** Refuses a URL the driver could not use. A blank URL means no Connect cluster. Never echoes a credential. */
    static void require(String url) {
        if (KafkaRegistryConfig.blank(url) == null) {
            return;
        }
        if (!isHttp(url)) {
            throw new IllegalArgumentException("connectUrl must be an http or https URL.");
        }
        if (AddressSecrets.hasAccount(url.strip())) {
            throw new IllegalArgumentException(
                    "connectUrl must not contain an account. Store the credential in the Connect credential field.");
        }
    }

    /** The one place the Connect endpoint is handed to the driver. A blank URL is no Connect cluster. */
    static void put(Map<String, String> options, String url, String credentials) {
        if (KafkaRegistryConfig.blank(url) == null) {
            return;
        }
        options.put(KafkaOptions.CONNECT_URL, url);
        if (KafkaRegistryConfig.blank(credentials) != null) {
            options.put(KafkaOptions.CONNECT_CREDENTIALS, credentials);
        }
    }

    private static boolean isHttp(String url) {
        String trimmed = url.strip();
        return trimmed.startsWith("https://") || trimmed.startsWith("http://");
    }
}
