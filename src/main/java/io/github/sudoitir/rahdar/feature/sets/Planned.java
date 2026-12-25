package io.github.sudoitir.rahdar.feature.sets;

import java.util.ArrayList;
import java.util.List;

/**
 * What applying one entry would do. Whether the caller may do it is told apart from that, so that a missing permission
 * hides neither a change nor what stands in its way.
 *
 * @param changes what differs, each field once; empty when the reader may not know, or nothing does
 * @param reason why it cannot be applied, whoever asks; null when it can
 * @param notes what to know before it is applied
 * @param operations the types of the operations that would make the change, in order
 * @param observed what was found and the changes do not show, such as the whole of an address of which they show the
 *     host. It is only part of the plan's etag, so it holds nothing that depends on the caller; null when there is
 *     nothing to add
 * @param missing the permission the caller lacks, in a sentence; null when none was found missing
 */
public record Planned(
        State state,
        List<Change> changes,
        String reason,
        List<String> notes,
        List<String> operations,
        String observed,
        String missing) {

    public enum State {
        /** It does not exist and would be made. */
        CREATE,
        /** It exists and would be changed. */
        CHANGE,
        /** It is as declared. */
        UNCHANGED,
        /** The cluster or a rule does not allow it. */
        BLOCKED,
        /** What is there could not be read, or the caller may not know it. */
        UNKNOWN;

        /** Whether applying can go on with it. */
        public boolean ready() {
            return this == CREATE || this == CHANGE || this == UNCHANGED;
        }
    }

    /** One field before and after; null is not set. A secret is never in either. */
    public record Change(String field, String before, String after) {}

    public static Planned create(List<Change> changes, List<String> notes, String operation) {
        return new Planned(State.CREATE, changes, null, notes, List.of(operation), null, null);
    }

    public static Planned change(List<Change> changes, List<String> notes, List<String> operations) {
        return new Planned(State.CHANGE, changes, null, notes, operations, null, null);
    }

    public static Planned unchanged(List<String> notes) {
        return new Planned(State.UNCHANGED, List.of(), null, notes, List.of(), null, null);
    }

    public static Planned blocked(List<Change> changes, String reason) {
        return new Planned(State.BLOCKED, changes, reason, List.of(), List.of(), null, null);
    }

    public static Planned unknown(String reason) {
        return new Planned(State.UNKNOWN, List.of(), reason, List.of(), List.of(), null, null);
    }

    /** What the caller may not read: the same for what exists and what does not. */
    public static Planned unreadable(String reason, String missing) {
        return unknown(reason).lacking(missing);
    }

    /**
     * Whether the caller may apply it: true when nothing would be done, and null when that cannot be told, as what is
     * there is not known.
     */
    public Boolean allowed() {
        if (missing != null) {
            return false;
        }
        return state == State.UNKNOWN ? null : Boolean.TRUE;
    }

    public Planned observing(String found) {
        return new Planned(state, changes, reason, notes, operations, found, missing);
    }

    public Planned lacking(String permission) {
        return new Planned(state, changes, reason, notes, operations, observed, permission);
    }

    public Planned noting(String note) {
        List<String> all = new ArrayList<>(notes);
        all.add(note);
        return new Planned(state, changes, reason, List.copyOf(all), operations, observed, missing);
    }
}
