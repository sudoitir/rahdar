package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.NoticeMessage.Severity;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import java.util.Arrays;
import java.util.Optional;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * What a channel can be told about an approval request, under the names of {@link HeldEvent.Kind}. A refused vote and the
 * start of a run are left out: nobody has to act on them.
 */
@Getter
@RequiredArgsConstructor
public enum ApprovalNoticeEvent {
    REQUESTED("Approval requested", "An approval request waits for a decision", Severity.WARNING),
    APPROVED("Approved", "An approval request was approved", Severity.INFO),
    REJECTED("Rejected", "An approval request was rejected", Severity.WARNING),
    CANCELLED("Cancelled", "An approval request was cancelled", Severity.INFO),
    EXPIRED("Expired", "An approval request expired", Severity.INFO),
    SUCCEEDED("Done", "An approval request was carried out", Severity.INFO),
    FAILED("Failed", "An approval request failed when it ran", Severity.WARNING),
    REFUSED("Not run", "An approved request was not run", Severity.WARNING),
    OUTCOME_UNKNOWN("Outcome unknown", "An approval request ended and its outcome is not known", Severity.CRITICAL);

    private final String heading;
    private final String minimal;
    private final Severity severity;

    static Optional<ApprovalNoticeEvent> of(HeldEvent.Kind kind) {
        return Arrays.stream(values())
                .filter(event -> event.name().equals(kind.name()))
                .findFirst();
    }

    HeldEvent.Kind kind() {
        return HeldEvent.Kind.valueOf(name());
    }
}
