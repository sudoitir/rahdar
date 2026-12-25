package io.github.sudoitir.rahdar.feature.sets;

import java.util.List;

/**
 * What applying one entry would do.
 *
 * @param changes what differs, each field once; empty when the reader may not know, or nothing does
 * @param reason why it cannot be applied; null when it can
 * @param notes what to know before it is applied
 * @param operations the types of the operations that would make the change, in order
 * @param detail what the changes leave out, such as the whole of an address of which they show the host. It is only part
 *     of the plan's etag; null when they leave nothing out
 */
public record Planned(
        State state, List<Change> changes, String reason, List<String> notes, List<String> operations, String detail) {

    public enum State {
        /** It does not exist and would be made. */
        CREATE,
        /** It exists and would be changed. */
        CHANGE,
        /** It is as declared. */
        UNCHANGED,
        /** The cluster or a rule does not allow it. */
        BLOCKED,
        /** The caller may not do it, or may not know what is there. */
        FORBIDDEN,
        /** What is there could not be read. */
        UNKNOWN;

        /** Whether applying can go on with it. */
        public boolean ready() {
            return this == CREATE || this == CHANGE || this == UNCHANGED;
        }
    }

    /** One field before and after; null is not set. A secret is never in either. */
    public record Change(String field, String before, String after) {}

    public static Planned create(List<Change> changes, List<String> notes, String operation) {
        return new Planned(State.CREATE, changes, null, notes, List.of(operation), null);
    }

    public static Planned change(List<Change> changes, List<String> notes, List<String> operations) {
        return new Planned(State.CHANGE, changes, null, notes, operations, null);
    }

    public static Planned unchanged() {
        return new Planned(State.UNCHANGED, List.of(), null, List.of(), List.of(), null);
    }

    public static Planned blocked(List<Change> changes, String reason) {
        return new Planned(State.BLOCKED, changes, reason, List.of(), List.of(), null);
    }

    public static Planned forbidden(List<Change> changes, String reason) {
        return new Planned(State.FORBIDDEN, changes, reason, List.of(), List.of(), null);
    }

    public static Planned unknown(String reason) {
        return new Planned(State.UNKNOWN, List.of(), reason, List.of(), List.of(), null);
    }

    public Planned withDetail(String left) {
        return new Planned(state, changes, reason, notes, operations, left);
    }
}
