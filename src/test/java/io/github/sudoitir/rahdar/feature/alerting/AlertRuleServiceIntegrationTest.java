package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleView;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

@ExtendWith(AdminAuthenticationExtension.class)
class AlertRuleServiceIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    AlertRuleService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    NotificationChannelRepository channels;

    private UUID clusterId;
    private UUID channelId;

    @BeforeEach
    void cluster() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        channelId = channels.save(new NotificationChannelEntity("n-" + UUID.randomUUID(), "SLACK", "{}", null))
                .getId();
    }

    @AfterEach
    void tearDown() {
        clusters.deleteById(clusterId);
        channels.deleteById(channelId);
    }

    private static AlertRuleRequest splitBrain(boolean enabled, List<UUID> channelIds) {
        return new AlertRuleRequest(
                "Split-brain", "STATE", null, null, null, "SPLIT_BRAIN", 0, "CRITICAL", null, enabled, channelIds);
    }

    @Test
    void aRuleCreatedSwitchedOffIsOff() {
        AlertRuleView created = service.create(clusterId, splitBrain(false, List.of()));

        assertThat(created.enabled()).isFalse();
        assertThat(service.list(clusterId))
                .filteredOn(r -> r.id().equals(created.id()))
                .singleElement()
                .satisfies(r -> assertThat(r.enabled()).isFalse());
    }

    @Test
    void anUpdateThatDoesNotNameChannelsKeepsThem() {
        UUID rule =
                service.create(clusterId, splitBrain(true, List.of(channelId))).id();

        assertThat(service.update(clusterId, rule, splitBrain(false, null)).channelIds())
                .containsExactly(channelId);
        assertThat(service.update(clusterId, rule, splitBrain(false, List.of())).channelIds())
                .isEmpty();
    }
}
