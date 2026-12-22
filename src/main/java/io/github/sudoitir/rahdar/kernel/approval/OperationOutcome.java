package io.github.sudoitir.rahdar.kernel.approval;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * How an operation ended, read from the audit events it wrote and from what its action threw. The audit events come
 * first: an action can return normally after doing only part of the work, and says so only there.
 *
 * @param affected how many things it changed, or null when no event says
 */
record OperationOutcome(OperationState state, Long affected, String error) {

    static final String REPORTED_THEN_FAILED =
            "The change was reported as done, and an error followed. Check whether it took effect: ";

    /** One audit event of the operation. */
    record Event(long id, Long parentId, String outcome, Long affected, String error) {}

    /**
     * What the action threw, when it threw.
     *
     * @param refused it was a missing permission
     * @param interrupted the work was cut off, so nobody can say how far it got
     */
    record Failure(String message, boolean refused, boolean interrupted) {}

    /** The outcome, or empty while an event still waits for its own. */
    static Optional<OperationOutcome> of(List<Event> events, Failure failure) {
        Set<Long> ids = events.stream().map(Event::id).collect(Collectors.toSet());
        // An event under another one of the same operation is an item of it, which its parent already counts.
        List<Event> top = events.stream()
                .filter(e -> e.parentId() == null || !ids.contains(e.parentId()))
                .toList();
        boolean pending = has(top, "PENDING");
        if (pending && failure == null) {
            return Optional.empty();
        }
        boolean done = has(top, "SUCCESS");
        boolean failed = has(top, "FAILURE");
        boolean refused = has(top, "REFUSED");
        boolean doubt = has(top, "IN_DOUBT") || pending || (failure != null && failure.interrupted());
        Long affected = affected(top);
        String error = failure != null
                ? failure.message()
                : top.stream()
                        .map(Event::error)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(null);
        if (doubt) {
            return Optional.of(new OperationOutcome(OperationState.OUTCOME_UNKNOWN, affected, error));
        }
        boolean partly = failed && affected != null && affected > 0;
        if (partly || (done && (failed || refused))) {
            return Optional.of(new OperationOutcome(OperationState.PARTIAL, affected, error));
        }
        if (failure != null && done) {
            return Optional.of(new OperationOutcome(
                    OperationState.OUTCOME_UNKNOWN, affected, REPORTED_THEN_FAILED + failure.message()));
        }
        if (failure != null) {
            OperationState state = failure.refused() ? OperationState.REFUSED : OperationState.FAILED;
            return Optional.of(new OperationOutcome(state, affected, error));
        }
        if (failed) {
            return Optional.of(new OperationOutcome(OperationState.FAILED, affected, error));
        }
        if (refused) {
            return Optional.of(new OperationOutcome(OperationState.REFUSED, null, error));
        }
        return Optional.of(new OperationOutcome(OperationState.SUCCEEDED, affected, null));
    }

    private static boolean has(List<Event> events, String outcome) {
        return events.stream().anyMatch(e -> outcome.equals(e.outcome()));
    }

    /** A refused event counts refusals, not changes. */
    private static Long affected(List<Event> events) {
        List<Long> counts = events.stream()
                .filter(e -> !"REFUSED".equals(e.outcome()))
                .map(Event::affected)
                .filter(Objects::nonNull)
                .toList();
        return counts.isEmpty()
                ? null
                : counts.stream().mapToLong(Long::longValue).sum();
    }
}
