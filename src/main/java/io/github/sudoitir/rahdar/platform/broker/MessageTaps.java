package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.model.ResourceId;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Copies of a destination's messages into a bounded holding queue that Rahdar drains, installed on one
 * node without touching how production traffic is routed. Capture and plugin registrations use it;
 * only systems that can copy traffic server-side provide it.
 *
 * <p>Install and remove are idempotent: the reconcilers that call them run on a schedule.
 */
public interface MessageTaps extends SystemExtension {

    /**
     * One tap.
     *
     * @param name the tap's name; also the name Rahdar finds it by in {@link #installed}
     * @param queue the holding queue, which is also its address
     * @param match the pattern the tap's settings are stored under, covering its objects and no other tap's
     * @param destination the destination whose messages are copied
     * @param filter which messages are copied, or {@code null} for all of them
     * @param ringSize the most messages the holding queue keeps; it drops the oldest beyond that
     * @param maxBytes the most bytes it keeps
     * @param expiry how long an unread copy lives
     * @param brokerRole the role that alone may read the holding queue
     */
    record TapSpec(
            String name,
            String queue,
            String match,
            String destination,
            String filter,
            long ringSize,
            long maxBytes,
            Duration expiry,
            String brokerRole) {}

    /** A queue as the broker reports it, and the filter that decides which messages it receives. */
    record TapSource(String queue, String destination, String filter) {}

    /** How a tap's holding object is read, and so what the drain keeps to know where it is. */
    enum Reading {

        /** A queue the drain takes messages from, settling each batch in a transaction. */
        CONSUME,

        /** A log the drain reads forward from an offset it stores, taking nothing off it. */
        STREAM
    }

    /** How the holding object of this system's taps is read. */
    default Reading reading() {
        return Reading.CONSUME;
    }

    /**
     * The holding queue of the tap called {@code tapName}: the name it is created and read under. Most systems derive
     * it from the tap's name; a system whose queues live in a namespace names the namespace too.
     */
    default String holdingQueue(String tapName) {
        return tapName + ".q";
    }

    /** The log a {@link Reading#STREAM} tap's holding queue is, as the SDK names it. */
    default ResourceId holdingLog(String holdingQueue) {
        throw new UnsupportedOperationException("This system's taps are not read as a log.");
    }

    /**
     * Whether a tap copies at the cluster, so one node's tap serves every node. A system whose cluster is read as one
     * has a single holding object, and draining it from every node would store every message once per node.
     */
    default boolean clusterWide() {
        return false;
    }

    /** Whether the tap is drained over a URL each node registers; false where the cluster's endpoints are shared. */
    default boolean drainsOverNodeUrl() {
        return true;
    }

    /** The protocol a drain speaks, in the words an operator reads when a node lacks its URL. */
    default String dataProtocol() {
        return "Core";
    }

    /** Whether the tap restricts the holding object to a broker role Rahdar is configured with. */
    default boolean restrictsToBrokerRole() {
        return true;
    }

    /** What a capture on this system cannot copy, by notice code, so a result built from it says so. */
    default List<String> blindSpots() {
        return List.of();
    }

    /** The queue a tap would copy, as this node reports it, or empty when the node does not have it. */
    Optional<TapSource> source(UUID clusterId, UUID nodeId, String queue);

    /**
     * Install the tap, or confirm it is installed, and check that the broker really has it.
     *
     * @throws TapRefusal when the broker's configuration means the tap would copy nothing or leave the
     *     copies unguarded
     */
    void install(UUID clusterId, UUID nodeId, TapSpec spec);

    /**
     * Bring an installed tap back in line with what it copies, where that can change after the install, such as the
     * bindings of the queue a tap follows. The reconciler calls it each pass for a tap that is healthy.
     */
    default void follow(UUID clusterId, UUID nodeId, TapSpec spec) {}

    /** Remove the tap's objects; whatever is already gone is a success. */
    void remove(UUID clusterId, UUID nodeId, String name, String queue, boolean disconnectConsumers);

    /** Remove the settings stored under a pattern. */
    void removeSettings(UUID clusterId, UUID nodeId, String match);

    /** The names of the taps on the node that start with this prefix. */
    List<String> installed(UUID clusterId, UUID nodeId, String prefix);

    /** The copies the broker dropped because the holding queue was full or they expired unread; empty when unknown. */
    OptionalLong dropped(UUID clusterId, UUID nodeId, String queue);

    /**
     * What installing a tap for {@code address} creates on a node, one line per object, in this system's own words:
     * the dry run states it before an operator agrees to a change in routing.
     *
     * @param name the tap's name
     * @param ringSize the most messages its holding queue keeps
     */
    List<String> previewObjects(String name, String address, long ringSize);

    /** What the install creates once per instance and not per tap, in the same words; empty when there is none. */
    List<String> previewSharedObjects(String match);

    /** The configuration an operator would add to make a {@link TapRefusal} go away. */
    String settingsSnippet(TapSpec spec);

    /**
     * The tap's holding queue passed its bound and was removed to protect the broker, so what it held and what
     * arrived until it is re-created is lost. The next pass installs the tap again.
     */
    class TapOverflow extends RuntimeException {

        public TapOverflow(String message) {
            super(message);
        }
    }

    /** The tap cannot be installed, and the next pass will not change that. */
    class TapRefusal extends RuntimeException {

        private final String snippet;

        public TapRefusal(String message, String snippet) {
            super(message);
            this.snippet = snippet;
        }

        /** The configuration that would make the install succeed, or {@code null} when none would. */
        public String snippet() {
            return snippet;
        }
    }
}
