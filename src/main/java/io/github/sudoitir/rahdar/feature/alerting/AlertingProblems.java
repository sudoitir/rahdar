package io.github.sudoitir.rahdar.feature.alerting;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of alert rules and notification delivery (ADR-0260). */
public final class AlertingProblems {

    public static final ProblemType DELIVERY_NOT_DEAD = ProblemType.define(
            "delivery-not-dead",
            "Conflict",
            "Only a notification delivery that failed permanently can be retried, and this one is not in that state. Wait for it to finish or fail.",
            CONFLICT);

    public static final ProblemType DUPLICATE_CHANNEL_NAME = ProblemType.define(
            "duplicate-channel-name",
            "Conflict",
            "A notification channel with this name already exists. Choose another name.",
            CONFLICT);

    private AlertingProblems() {}
}
