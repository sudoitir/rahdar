package io.github.sudoitir.rahdar.platform.clusters;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Something a feature knows about one cluster that belongs on its Overview: items that need attention, and recent
 * activity. Called with the caller's identity carried to it, so a source checks its own permissions. A source never
 * reads a broker: it answers from its own store or cache.
 */
public interface ClusterSignalSource {

    /** Stable id, used in the response: {@code alerts}, {@code setup-review}, {@code events}. */
    String id();

    /** For people: "Alerts", "Setup review", "Broker events". */
    String label();

    /**
     * What needs attention now, most severe first, at most {@code limit}.
     *
     * @return {@link SignalRead#notApplicable()} when this source has nothing of the kind for the cluster
     */
    SignalRead attention(UUID clusterId, int limit);

    /**
     * The newest activity, newest first, at most {@code limit}.
     *
     * @return {@link SignalRead#notApplicable()} when this source has nothing of the kind for the cluster
     */
    SignalRead activity(UUID clusterId, int limit);

    /** What a source could say. */
    enum SignalState {
        OK,
        /** The caller may not read it; {@link SignalRead#permission()} names what would show it. */
        WITHHELD,
        /** The cluster has nothing of this kind, so the Overview leaves the source out. */
        NOT_APPLICABLE,
        UNAVAILABLE
    }

    /** How much a signal asks of the operator. */
    enum SignalSeverity {
        CRITICAL,
        WARNING,
        INFO
    }

    /**
     * One thing to look at or one thing that happened.
     *
     * @param kind {@code alert}, {@code alert-fired}, {@code alert-resolved}, {@code setup-finding} or
     *     {@code broker-event}
     * @param words what it says, in a sentence for people
     * @param atExact true when {@code at} is a recorded time, false when it is when this server first saw it
     * @param path relative to the cluster, such as {@code alerts} or {@code artemis/setup-review}; or null
     */
    record ClusterSignal(
            String id,
            String kind,
            SignalSeverity severity,
            String subject,
            String words,
            Instant at,
            boolean atExact,
            String path) {}

    /**
     * What one source answered.
     *
     * @param truncated how many more there were than {@code items} holds
     * @param reason why the state is not OK, in words; an OK source may carry a note
     * @param permission the permission that would show a WITHHELD source, or null
     */
    record SignalRead(SignalState state, List<ClusterSignal> items, int truncated, String reason, String permission) {

        public SignalRead {
            items = items == null ? List.of() : List.copyOf(items);
        }

        public static SignalRead ok(List<ClusterSignal> items, int truncated) {
            return new SignalRead(SignalState.OK, items, truncated, null, null);
        }

        public static SignalRead notApplicable() {
            return new SignalRead(SignalState.NOT_APPLICABLE, List.of(), 0, null, null);
        }

        public static SignalRead withheld(String reason, String permission) {
            return new SignalRead(SignalState.WITHHELD, List.of(), 0, reason, permission);
        }
    }
}
