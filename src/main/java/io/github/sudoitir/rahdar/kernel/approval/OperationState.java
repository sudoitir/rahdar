package io.github.sudoitir.rahdar.kernel.approval;

/** Where an operation stands: waiting for a decision, running, or how it ended. */
public enum OperationState {
    /** Waits for an approver. */
    HELD,
    /** Approved, and about to run or waiting for its requester to run it. */
    APPROVED,
    REJECTED,
    CANCELLED,
    EXPIRED,
    RUNNING,
    SUCCEEDED,
    /** Part of it was done, and part failed. */
    PARTIAL,
    FAILED,
    REFUSED,
    /** It may or may not have taken effect. */
    OUTCOME_UNKNOWN
}
