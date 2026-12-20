package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps.TapRefusal;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps.TapSpec;
import io.github.sudoitir.rahdar.platform.broker.RahdarNames;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Installs and removes one capture tap on one node (ADR-0062 D1).
 *
 * <p>A tap is a bounded, restricted second copy of one address's traffic, installed beside
 * production routing and never in its way: the broker system's {@link MessageTaps} says how.
 * Capture owns what is Rahdar's about it: the names, the broker role it restricts the queue to
 * and the bounds it holds the queue to.
 *
 * <p>Removal is always an explicit act: none of a tap's objects disappears on a broker restart
 * (ADR-0065). Both directions are idempotent, because the reconciler is the only caller and it
 * runs on a schedule.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CaptureTap {

    private final SystemExtensions extensions;
    private final CaptureProperties properties;

    /** What one tap covers: a source address on a node, for a subscription. */
    public record Spec(UUID subscriptionId, String address, long ringSize, String filter) {}

    // ---- install ---------------------------------------------------------

    /**
     * Install, or confirm already installed. Returns the tap's name, which is also its divert's name.
     *
     * @throws CaptureRefusedException when the broker's configuration means capture
     *     would either see nothing or leave payload unguarded — both of which are worse
     *     than not capturing at all.
     */
    public String install(UUID clusterId, UUID nodeId, String instanceId, Spec spec) {
        if (taps(clusterId).restrictsToBrokerRole()) {
            requireBrokerRole();
        }
        String name = CaptureNames.of(instanceId, spec.address(), spec.subscriptionId());
        try {
            taps(clusterId)
                    .install(
                            clusterId,
                            nodeId,
                            tapSpec(clusterId, instanceId, name, spec.address(), spec.filter(), spec.ringSize()));
        } catch (TapRefusal e) {
            throw new CaptureRefusedException(e.getMessage(), e.snippet());
        }
        return name;
    }

    /** Bring a healthy tap in line with what it copies, for a system whose source changes under it. */
    public void follow(UUID clusterId, UUID nodeId, String instanceId, Spec spec) {
        String name = CaptureNames.of(instanceId, spec.address(), spec.subscriptionId());
        taps(clusterId)
                .follow(
                        clusterId,
                        nodeId,
                        tapSpec(clusterId, instanceId, name, spec.address(), spec.filter(), spec.ringSize()));
    }

    /**
     * Remove a tap, and the shared settings with it once this instance has no tap left
     * on the node. Idempotent: anything already gone is a success.
     */
    public void remove(UUID clusterId, UUID nodeId, String instanceId, String name) {
        MessageTaps taps = taps(clusterId);
        taps.remove(clusterId, nodeId, name, taps.holdingQueue(name), false);
        if (installedNames(clusterId, nodeId, instanceId).isEmpty()) {
            // Only this instance's settings: another Rahdar's capture queues keep their DROP
            // policy and their restriction for as long as that Rahdar has taps (ADR-0079).
            taps.removeSettings(clusterId, nodeId, CaptureNames.matchFor(instanceId));
            // The shared match earlier versions wrote for every instance goes only once no
            // capture divert from any instance is left on this node.
            if (taps.installed(clusterId, nodeId, RahdarNames.CAPTURE_PREFIX).isEmpty()) {
                taps.removeSettings(clusterId, nodeId, CaptureNames.LEGACY_MATCH);
            }
        }
    }

    /**
     * Capture queues are restricted to Rahdar's own broker role, and Rahdar cannot discover
     * which role that is. With no role configured there is nothing to restrict to, so capture
     * is refused rather than installed readable by whoever the broker authorises (ADR-0079).
     */
    private void requireBrokerRole() {
        String role = properties.brokerRole();
        if (role == null || role.isBlank()) {
            throw new CaptureRefusedException(
                    "Capture restricts its queues to the broker role Rahdar's own user holds, and none is configured."
                            + " Set rahdar.capture.broker-role (RAHDAR_CAPTURE_BROKER_ROLE) to that"
                            + " role, then capture starts on the next pass.",
                    null);
        }
        if ("amq".equals(role) && warnedDefaultRole.compareAndSet(false, true)) {
            log.warn(
                    "Capture queues are restricted to the broker role 'amq', which every user created by `artemis create`"
                            + " holds. Give Rahdar's broker user a dedicated role and set"
                            + " rahdar.capture.broker-role to it.");
        }
    }

    private final AtomicBoolean warnedDefaultRole = new AtomicBoolean();

    /** The capture taps this instance owns on this node — the reconciler's actual state. */
    public List<String> installedNames(UUID clusterId, UUID nodeId, String instanceId) {
        return taps(clusterId).installed(clusterId, nodeId, RahdarNames.CAPTURE_PREFIX + instanceId + '.');
    }

    /** The configuration an operator would add to make a refusal go away. */
    public String captureBrokerXml(UUID clusterId, String instanceId, long ringSize) {
        return taps(clusterId).settingsSnippet(tapSpec(clusterId, instanceId, null, null, null, ringSize));
    }

    /** What a tap for one address creates, in the cluster's system's words, for the dry run. */
    public List<String> previewObjects(UUID clusterId, String name, String address, long ringSize) {
        return taps(clusterId).previewObjects(name, address, ringSize);
    }

    /** What the capture creates once per instance, in the same words; empty for a system with none. */
    public List<String> previewSharedObjects(UUID clusterId, String match) {
        return taps(clusterId).previewSharedObjects(match);
    }

    /** The holding queue of a tap on this cluster's system, under the name it is created and read by. */
    public String holdingQueue(UUID clusterId, String name) {
        return taps(clusterId).holdingQueue(name);
    }

    /** How the cluster's system reads its taps' holding queues. */
    public MessageTaps.Reading reading(UUID clusterId) {
        return taps(clusterId).reading();
    }

    /** The holding log of a tap, for a system whose taps are read as logs. */
    public ResourceId holdingLog(UUID clusterId, String name) {
        MessageTaps taps = taps(clusterId);
        return taps.holdingLog(taps.holdingQueue(name));
    }

    /** Whether one node's tap serves the whole cluster, so only one node is tapped and drained. */
    public boolean clusterWide(UUID clusterId) {
        return taps(clusterId).clusterWide();
    }

    /** Whether nodes drain over a URL of their own, and the protocol it speaks. */
    public boolean drainsOverNodeUrl(UUID clusterId) {
        return taps(clusterId).drainsOverNodeUrl();
    }

    public String dataProtocol(UUID clusterId) {
        return taps(clusterId).dataProtocol();
    }

    /** Whether the cluster's system can tap its queues at all. */
    public boolean offered(UUID clusterId) {
        return extensions.forCluster(clusterId, MessageTaps.class).isPresent();
    }

    /** What the cluster's system cannot copy, by notice code. */
    public List<String> blindSpots(UUID clusterId) {
        return extensions
                .forCluster(clusterId, MessageTaps.class)
                .map(MessageTaps::blindSpots)
                .orElse(List.of());
    }

    private MessageTaps taps(UUID clusterId) {
        return extensions.require(clusterId, MessageTaps.class);
    }

    private TapSpec tapSpec(
            UUID clusterId, String instanceId, String name, String address, String filter, long ringSize) {
        return new TapSpec(
                name,
                name == null ? null : taps(clusterId).holdingQueue(name),
                CaptureNames.matchFor(instanceId),
                address,
                filter,
                ringSize,
                properties.maxRingBytes().toBytes(),
                properties.expiry(),
                properties.brokerRole());
    }
}
