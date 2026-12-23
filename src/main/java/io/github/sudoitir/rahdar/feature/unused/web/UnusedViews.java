package io.github.sudoitir.rahdar.feature.unused.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The API of a cluster's unused topics and queues. */
public final class UnusedViews {

    private UnusedViews() {}

    /**
     * @param at when this was worked out
     * @param quietDays how many days nothing may have happened before something counts as unused
     * @param topics whether these are topics, whose readers are seen only when they have a group; otherwise queues
     * @param judged how many topics or queues were looked at
     * @param notKnown how many of them could not be judged, such as those not watched for long enough
     */
    public record UnusedView(
            @Schema(requiredMode = REQUIRED) UUID clusterId,
            @Schema(requiredMode = REQUIRED) Instant at,
            @Schema(requiredMode = REQUIRED) long quietDays,
            @Schema(requiredMode = REQUIRED) boolean topics,
            @Schema(requiredMode = REQUIRED) int judged,
            @Schema(requiredMode = REQUIRED) int notKnown,
            @Schema(requiredMode = REQUIRED) List<UnusedItemView> unused) {}

    /**
     * @param id its canonical id, or null when that is not known
     * @param waiting the messages still in it, or null when that is not known
     * @param since its last use; where {@code everUsed} is false, the start of the watch instead
     */
    public record UnusedItemView(
            @Schema(nullable = true) String id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) Long waiting,
            @Schema(requiredMode = REQUIRED) Instant since,
            @Schema(requiredMode = REQUIRED) boolean everUsed) {}
}
