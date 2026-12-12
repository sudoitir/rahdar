package io.github.sudoitir.rahdar.feature.events;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.TopicDef;

/** Broker notification history. Module descriptor (ADR-0070). */
public final class EventsModule {

    /** The data-carrying broker-event topic (ADR-0027). */
    public static final String TOPIC = "events";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("events")
            .title("Broker events")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .apiPrefix("/api/v1/clusters/{clusterId}/events")
            .settingKey(EventsSettings.BUFFER_SIZE)
            .settingKey(EventsSettings.FLUSH)
            .streamTopic(TopicDef.data(TOPIC, null))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.EVENTS_LIVE,
                    "Live events",
                    "activity",
                    ClusterFeatureDef.capability("notifications")))
            .build();

    private EventsModule() {}
}
