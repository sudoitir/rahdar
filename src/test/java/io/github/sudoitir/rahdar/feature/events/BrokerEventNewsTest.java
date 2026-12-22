package io.github.sudoitir.rahdar.feature.events;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.notification.EventTypes;
import io.github.sudoitir.rahdar.feature.events.web.EventViews.BrokerEventView;
import io.github.sudoitir.rahdar.kernel.core.Cursor;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** The read behind an Overview's broker events: older news is found behind any number of newer deliveries. */
@ExtendWith(AdminAuthenticationExtension.class)
class BrokerEventNewsTest extends PostgresIntegrationTest {

    @Autowired
    BrokerEventService events;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    private final UUID clusterId = UUID.randomUUID();

    @BeforeEach
    void seedCluster() {
        jdbc.update(
                "INSERT INTO cluster (id, name, system) VALUES (:id, :name, 'artemis')",
                Map.of("id", clusterId, "name", "events-news-" + clusterId));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM cluster WHERE id = :id", Map.of("id", clusterId));
    }

    private void event(String type) {
        jdbc.update(
                "INSERT INTO broker_event (occurred_at, type, cluster_id) VALUES (now(), :type, :c)",
                Map.of("type", type, "c", clusterId));
    }

    @Test
    void theTypesLeftOutDoNotUseUpThePage() {
        event(EventTypes.RESOURCE_CREATED);
        event(EventTypes.CLIENT_DISCONNECTED);
        for (int i = 0; i < 5; i++) {
            event(EventTypes.MESSAGE_DELIVERED);
        }

        var page = events.page(
                clusterId,
                new BrokerEventQuery(
                        null, BrokerEventSignals.TRAFFIC, null, null, null, null, 1, 2, new Cursor(Long.MAX_VALUE, 0)));

        assertThat(page.data())
                .extracting(BrokerEventView::type)
                .containsExactly(EventTypes.CLIENT_DISCONNECTED, EventTypes.RESOURCE_CREATED);
    }
}
