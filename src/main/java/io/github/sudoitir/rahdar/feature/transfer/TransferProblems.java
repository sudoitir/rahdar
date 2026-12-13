package io.github.sudoitir.rahdar.feature.transfer;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.GONE;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of cross-broker message transfer and log copy (ADR-0260). */
public final class TransferProblems {

    public static final ProblemType TRANSFER_NODE_UNMANAGED = ProblemType.define(
            "transfer-node-unmanaged",
            "Transfer refused",
            "A node of the cluster has not been read yet or has no management address, so it cannot take part. Wait for the next scrape or set its address.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_NOTHING_SELECTED = ProblemType.define(
            "transfer-nothing-selected",
            "Transfer refused",
            "The selection names no messages: no id was given, or a filter selection has no filter. Select messages, or choose the whole queue.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_INVALID_FILTER = ProblemType.define(
            "transfer-invalid-filter",
            "Transfer refused",
            "The filter is not one complete selector expression, so it cannot be limited to the messages that existed when the transfer started. Check its parentheses and quotes.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_TARGET_UNKNOWN = ProblemType.define(
            "transfer-target-unknown",
            "Transfer refused",
            "The target is neither a subscription nor a destination of the target cluster. Name one that exists there.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_NOT_A_SUBSCRIPTION = ProblemType.define(
            "transfer-not-a-subscription",
            "Transfer refused",
            "The resource is not a subscription of this cluster. Name a subscription of the cluster.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_TARGET_DESTINATION = ProblemType.define(
            "transfer-target-destination",
            "Transfer refused",
            "The subscription is bound to a different destination than the one named. Name the subscription to send to its own destination.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_REFUSED = ProblemType.define(
            "transfer-refused",
            "Transfer refused",
            "The transfer fails a check made when it runs, such as a source whose content the policy masks. The detail lists the reasons.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_UNACKNOWLEDGED = ProblemType.define(
            "transfer-unacknowledged",
            "Transfer refused",
            "The preview raised warnings that were not acknowledged. Acknowledge each warning the detail lists, then run it again.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_CONFIRMATION_MISMATCH = ProblemType.define(
            "transfer-confirmation-mismatch",
            "Transfer refused",
            "A move is confirmed by sending the source subscription's name as confirmSubscription, and it was missing or different. Send the exact name.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_SIZE_UNKNOWN = ProblemType.define(
            "transfer-size-unknown",
            "Transfer refused",
            "How many messages the transfer selects is not known, so it cannot be held to the safety cap. Confirm the override to run it.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_NOT_RETURNABLE = ProblemType.define(
            "transfer-not-returnable",
            "Transfer refused",
            "Only a move between two nodes holds messages in staging, and this run holds none to return.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType TRANSFER_PREVIEW_EXPIRED = ProblemType.define(
            "transfer-preview-expired",
            "Transfer refused",
            "The preview expired, and the queues may have changed since. Preview again and confirm what it shows.",
            GONE);

    public static final ProblemType TRANSFER_RUN_STARTED = ProblemType.define(
            "transfer-run-started",
            "Conflict",
            "This transfer has already been started. Preview again to run it again.",
            CONFLICT);

    public static final ProblemType TRANSFER_PLAN_MISMATCH = ProblemType.define(
            "transfer-plan-mismatch",
            "Conflict",
            "The transfer plan sent is not the one that was previewed, so nothing moved. Preview the transfer again and confirm what it shows.",
            CONFLICT);

    public static final ProblemType TRANSFER_RUN_NOT_RUNNING = ProblemType.define(
            "transfer-run-not-running",
            "Conflict",
            "The transfer is not running, so there is nothing to stop.",
            CONFLICT);

    public static final ProblemType TRANSFER_RUN_NOT_RESUMABLE = ProblemType.define(
            "transfer-run-not-resumable",
            "Conflict",
            "Only a run that stopped, was interrupted or failed can be resumed or returned.",
            CONFLICT);

    public static final ProblemType TRANSFER_CONCURRENCY_LIMIT = ProblemType.define(
            "transfer-concurrency-limit",
            "Conflict",
            "The most transfers allowed at once are already running. Wait for one to finish.",
            CONFLICT);

    public static final ProblemType TRANSFER_RUN_STATE = ProblemType.define(
            "transfer-run-state",
            "Conflict",
            "The transfer changed state while the request was made. Reload it and try again.",
            CONFLICT);

    public static final ProblemType TRANSFER_RUN_IN_PROGRESS = ProblemType.define(
            "transfer-run-in-progress",
            "Conflict",
            "Another transfer is already running from the same queue. Wait for it to finish, or stop it.",
            CONFLICT);

    public static final ProblemType TRANSFER_NOT_ORPHANED = ProblemType.define(
            "transfer-not-orphaned",
            "Conflict",
            "The staging queue belongs to a transfer that can still be resumed or returned. Resume or return that run instead.",
            CONFLICT);

    public static final ProblemType APPEND_ONLY = ProblemType.define(
            "append-only",
            "Conflict",
            "A partitioned log is append-only, so its records cannot be moved. Copy them instead.",
            CONFLICT);

    public static final ProblemType DIFFERENT_SYSTEM = ProblemType.define(
            "different-system",
            "Conflict",
            "A copy stays within one system, and the source and the target run different ones. Choose a target on the same system.",
            CONFLICT);

    private TransferProblems() {}
}
