package io.github.sudoitir.rahdar.system.kafka;

import java.net.URI;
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
        if (hasUserInfo(url)) {
            throw new IllegalArgumentException(
                    "connectUrl must not contain an account. Store the credential in the Connect credential field.");
        }
    }

    /**
     * The one place the Connect endpoint is handed to the driver. The driver's option constants arrive with the
     * OpenBroker release that serves Connect, so until then nothing is passed on: wiring them here is the whole
     * change. The URL belongs in {@code KafkaConnectionOptions#dialedUrls} at the same time, so it is checked
     * against the endpoint policy on every connect.
     */
    static void put(Map<String, String> options, String url, String credentials) {
        // Intentionally empty until the driver takes connect.url and connect.credentials.
    }

    private static boolean isHttp(String url) {
        String trimmed = url.strip();
        return trimmed.startsWith("https://") || trimmed.startsWith("http://");
    }

    /** An account in the URL would be sent in the clear and would bypass the sealed credential. */
    private static boolean hasUserInfo(String url) {
        try {
            return URI.create(url.strip()).getUserInfo() != null;
        } catch (IllegalArgumentException _) {
            return url.contains("@");
        }
    }
}
