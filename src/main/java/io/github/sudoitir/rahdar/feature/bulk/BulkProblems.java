package io.github.sudoitir.rahdar.feature.bulk;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.GONE;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of bulk queue operations (ADR-0260). */
public final class BulkProblems {

    public static final ProblemType BULK_NOTHING_SELECTED = ProblemType.define(
            "bulk-nothing-selected",
            "Bulk run refused",
            "No subscription matches the selection. Widen the selection and preview again.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType BULK_SUBSCRIPTION_CAP_EXCEEDED = ProblemType.define(
            "bulk-subscription-cap-exceeded",
            "Bulk run refused",
            "More subscriptions matched than a bulk run may take (the bulk subscription cap). Narrow the selection.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType BULK_PREVIEW_EXPIRED = ProblemType.define(
            "bulk-preview-expired",
            "Bulk run refused",
            "The preview expired and queues may have changed since. Preview again and confirm what it shows.",
            GONE);

    public static final ProblemType BULK_RUN_STARTED = ProblemType.define(
            "bulk-run-started",
            "Conflict",
            "This bulk run has already been executed. Preview again to run it again.",
            CONFLICT);

    public static final ProblemType BULK_PLAN_MISMATCH = ProblemType.define(
            "bulk-plan-mismatch",
            "Conflict",
            "The bulk plan sent is not the one that was previewed, so nothing ran. Preview the bulk operation again and confirm what it shows.",
            CONFLICT);

    public static final ProblemType BULK_RUN_IN_PROGRESS = ProblemType.define(
            "bulk-run-in-progress",
            "Conflict",
            "Another bulk run is executing on this cluster. Wait for it to finish, or stop it.",
            CONFLICT);

    public static final ProblemType BULK_RUN_NOT_RUNNING = ProblemType.define(
            "bulk-run-not-running",
            "Conflict",
            "The bulk run is not executing, so there is nothing to stop.",
            CONFLICT);

    private BulkProblems() {}
}
