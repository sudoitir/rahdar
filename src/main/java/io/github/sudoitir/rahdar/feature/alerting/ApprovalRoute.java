package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.kernel.gate.HeldRequestChanged;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** What one channel is told about approval requests, as it is stored. */
record ApprovalRoute(UUID channelId, Facts facts, Instant updatedAt, String updatedBy) {

    /**
     * What a route says, in one order, so that two that say the same are equal. The approval gate holds it.
     *
     * @param environmentIds empty means any; with {@code clusterIds} both have to match, as in an approval policy
     * @param standsAsideFor the plugin that tells this channel itself about what it holds, or {@code null}
     * @param handedOver it came from that plugin and nobody changed it here, so the plugin may still change it
     * @param settled the plugin was disabled since, so the route has started and is this installation's
     */
    record Facts(
            List<ApprovalNoticeEvent> events,
            ApprovalNoticeContent content,
            List<UUID> environmentIds,
            List<UUID> clusterIds,
            String standsAsideFor,
            boolean handedOver,
            boolean settled) {

        Facts {
            events = inOrder(events);
            environmentIds = inOrder(environmentIds);
            clusterIds = inOrder(clusterIds);
        }

        private static <T extends Comparable<? super T>> List<T> inOrder(Collection<T> values) {
            return values == null
                    ? List.of()
                    : values.stream()
                            .filter(Objects::nonNull)
                            .distinct()
                            .sorted()
                            .toList();
        }

        boolean limited() {
            return !environmentIds.isEmpty() || !clusterIds.isEmpty();
        }

        boolean covers(UUID clusterId, UUID environmentId) {
            return names(environmentIds, environmentId) && names(clusterIds, clusterId);
        }

        private static boolean names(List<UUID> chosen, UUID id) {
            return chosen.isEmpty() || (id != null && chosen.contains(id));
        }

        /** Whether the channel is told the same, whoever else tells it. */
        boolean tellsTheSame(Facts other) {
            return events.equals(other.events)
                    && content == other.content
                    && environmentIds.equals(other.environmentIds)
                    && clusterIds.equals(other.clusterIds);
        }

        /** Whether it came from this plugin and nobody changed it here. */
        boolean cameFrom(String pluginId) {
            return handedOver && pluginId.equals(standsAsideFor);
        }

        Facts settledAs(boolean started) {
            return new Facts(events, content, environmentIds, clusterIds, standsAsideFor, handedOver, started);
        }

        /** Whether it was handed over and never started. */
        boolean waits() {
            return handedOver && !settled;
        }
    }

    /**
     * Whether nothing is sent for this request, because the plugin that decides now tells the channel about it. It tells
     * only about what it held. What it handed over does not start before it is disabled, whoever held the request.
     *
     * @param decidingPlugin the plugin that decides now, or {@code null}
     */
    boolean silent(String decidingPlugin, HeldRequestChanged request) {
        return decidingPlugin != null
                && decidingPlugin.equals(facts.standsAsideFor())
                && (facts.waits() || decidingPlugin.equals(request.providerId()));
    }
}
