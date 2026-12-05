package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.platform.broker.BrokerAccount;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The five-second answer: is this cluster healthy, who is live, what is wrong.
 *
 * @param level the rolled-up severity
 * @param liveEndpointNames names of endpoints currently serving traffic
 * @param splitBrain the worst split-brain status across the cluster's pairs
 * @param replicationBehind any pair whose backup is not caught up
 * @param notes human-readable lines, one per abnormal finding; empty when healthy
 * @param credentialRejections the accounts a broker refused, with the nodes that refused them
 */
public record ClusterHealth(
        UUID clusterId,
        Level level,
        List<String> liveEndpointNames,
        SplitBrainStatus splitBrain,
        boolean replicationBehind,
        List<String> notes,
        List<CredentialRejection> credentialRejections) {

    /** One account the brokers refused, and the nodes that refused it. */
    public record CredentialRejection(BrokerAccount account, List<String> nodeNames) {}

    /**
     * Collects a verdict's notes by how bad each finding is, so {@link #ordered()} lists what is critical first,
     * then what is degraded, then what could not be read. Insertion order holds within a group.
     */
    public static final class Notes {
        private final List<String> critical = new ArrayList<>();
        private final List<String> degraded = new ArrayList<>();
        private final List<String> unread = new ArrayList<>();

        /** A finding that makes the cluster critical. */
        public Notes critical(String note) {
            critical.add(note);
            return this;
        }

        /** A finding that makes the cluster degraded. */
        public Notes degraded(String note) {
            degraded.add(note);
            return this;
        }

        /** Something that could not be read, so a condition is not ruled out. */
        public Notes unread(String note) {
            unread.add(note);
            return this;
        }

        /** Critical first, then degraded, then unread. */
        public List<String> ordered() {
            List<String> all = new ArrayList<>(critical);
            all.addAll(degraded);
            all.addAll(unread);
            return List.copyOf(all);
        }
    }

    public enum Level {
        /** Nothing wrong. Rendered near-monochrome. */
        OK,
        /** Replication behind, a stopped manageable endpoint, or a suspected split-brain. */
        DEGRADED,
        /** Confirmed split-brain. */
        CRITICAL,
        /** No endpoint has ever been contacted. */
        UNKNOWN
    }
}
