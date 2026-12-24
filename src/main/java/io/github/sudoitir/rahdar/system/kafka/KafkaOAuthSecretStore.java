package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.kernel.security.TableSealedStore;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The sealed OAuth client secret on {@code kafka_connection}, for key rotation (ADR-0132). */
@Component
class KafkaOAuthSecretStore extends TableSealedStore {

    KafkaOAuthSecretStore(JdbcTemplate jdbc) {
        super(jdbc, "kafka_connection", "oauth_secret", List.of("cluster_id"));
    }

    @Override
    public boolean reachesBrokers() {
        return true;
    }
}
