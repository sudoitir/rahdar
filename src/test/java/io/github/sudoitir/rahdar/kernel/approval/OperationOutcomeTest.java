package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.approval.OperationOutcome.Event;
import io.github.sudoitir.rahdar.kernel.approval.OperationOutcome.Failure;
import java.util.List;
import org.junit.jupiter.api.Test;

/** How an operation ended, from its audit events and what its action threw. */
class OperationOutcomeTest {

    private static final Failure BROKE = new Failure("The broker went away.", false, false);

    private static Event event(long id, Long parent, String outcome, Long affected, String error) {
        return new Event(id, parent, outcome, affected, error);
    }

    private static OperationOutcome of(Failure failure, Event... events) {
        return OperationOutcome.of(List.of(events), failure).orElseThrow();
    }

    @Test
    void anActionThatReturnedAndWroteNoEventSucceeded() {
        assertThat(of(null)).isEqualTo(new OperationOutcome(OperationState.SUCCEEDED, null, null));
    }

    @Test
    void itIsNotOverWhileAnEventHasNoOutcome() {
        assertThat(OperationOutcome.of(List.of(event(1, null, "PENDING", null, null)), null))
                .isEmpty();
    }

    @Test
    void aFailureAfterPartOfTheWorkIsPartial() {
        assertThat(of(null, event(1, null, "FAILURE", 2L, "The coordinator moved.")))
                .isEqualTo(new OperationOutcome(OperationState.PARTIAL, 2L, "The coordinator moved."));
        assertThat(of(null, event(1, null, "SUCCESS", 5L, null), event(2, null, "FAILURE", null, "x"))
                        .state())
                .isEqualTo(OperationState.PARTIAL);
        assertThat(of(BROKE, event(1, null, "FAILURE", 2L, "x")).state()).isEqualTo(OperationState.PARTIAL);
    }

    @Test
    void aFailureThatChangedNothingFailed() {
        assertThat(of(null, event(1, null, "FAILURE", null, "Refused by the broker.")))
                .isEqualTo(new OperationOutcome(OperationState.FAILED, null, "Refused by the broker."));
        assertThat(of(BROKE)).isEqualTo(new OperationOutcome(OperationState.FAILED, null, BROKE.message()));
    }

    @Test
    void whatNobodyCanTellIsUnknown() {
        assertThat(of(null, event(1, null, "IN_DOUBT", null, "No confirmation."))
                        .state())
                .isEqualTo(OperationState.OUTCOME_UNKNOWN);
        assertThat(of(BROKE, event(1, null, "PENDING", null, null)).state()).isEqualTo(OperationState.OUTCOME_UNKNOWN);
        assertThat(of(new Failure("stopping", false, true)).state()).isEqualTo(OperationState.OUTCOME_UNKNOWN);
        // Said to be done, and then the commit failed.
        assertThat(of(BROKE, event(1, null, "SUCCESS", 1L, null)))
                .satisfies(o -> assertThat(o.state()).isEqualTo(OperationState.OUTCOME_UNKNOWN))
                .satisfies(o -> assertThat(o.error()).endsWith(BROKE.message()));
    }

    @Test
    void aMissingPermissionIsARefusal() {
        assertThat(of(new Failure("Needs queue:purge", true, false)).state()).isEqualTo(OperationState.REFUSED);
        assertThat(of(null, event(1, null, "REFUSED", 1L, "Needs queue:purge")))
                .isEqualTo(new OperationOutcome(OperationState.REFUSED, null, "Needs queue:purge"));
    }

    @Test
    void theItemsOfARunAreCountedByTheRunAlone() {
        assertThat(of(
                        null,
                        event(1, null, "SUCCESS", 12L, null),
                        event(2, 1L, "SUCCESS", 5L, null),
                        event(3, 1L, "FAILURE", null, "one queue is gone")))
                .isEqualTo(new OperationOutcome(OperationState.SUCCEEDED, 12L, null));
        // A parent outside the operation, such as the assistant's call or the request that was approved.
        assertThat(of(null, event(2, 1L, "SUCCESS", 5L, null)).affected()).isEqualTo(5L);
    }
}
