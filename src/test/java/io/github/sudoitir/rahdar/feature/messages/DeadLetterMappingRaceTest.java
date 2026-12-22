package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingRepository;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.GateProbe;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.RowRace;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

/** A mapping changed by someone else at the same moment is not removed as if it were still the one that was seen. */
class DeadLetterMappingRaceTest extends PostgresIntegrationTest {

    @Autowired
    DeadLetterMappings mappings;

    @Autowired
    DeadLetterMappingRepository stored;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private UUID clusterId;

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        clusters.deleteById(clusterId);
    }

    @Test
    void ofTwoChangesAtTheSameMomentTheLaterIsRefused() {
        jdbc.update("UPDATE plugin_install SET approval_provider = false");
        new GateProbe(jdbc).signIn("*");
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "race-" + UUID.randomUUID(), null, null))
                .getId();
        UUID id = stored.save(new DeadLetterMappingEntity(
                        clusterId, "kafka.topic/orders.dlt", List.of("kafka.topic/orders"), "bob"))
                .getId();

        Throwable later = RowRace.against(
                transactions,
                jdbc,
                () -> {
                    DeadLetterMappingEntity mapping = stored.findById(id).orElseThrow();
                    mapping.origins(List.of("kafka.topic/payments"));
                    stored.saveAndFlush(mapping);
                },
                () -> mappings.delete(clusterId, id));

        assertThat(later).isInstanceOf(StalePreviewException.class);
        assertThat(stored.findById(id)).isPresent();
    }
}
