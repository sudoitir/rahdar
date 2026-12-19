package io.github.sudoitir.rahdar.system.kafka.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/** The client-quota request and read shapes (ADR-0265). */
public final class KafkaQuotaViews {

    private KafkaQuotaViews() {}

    /** One part of a quota entity: a user, a client id or an IP, named or the default. */
    public record EntityPart(
            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"user", "client-id", "ip"})
            String type,

            @Schema(nullable = true, description = "Null is the default of this type.")
            String name) {}

    public record QuotaView(
            @Schema(requiredMode = REQUIRED) List<EntityPart> entity,

            @Schema(requiredMode = REQUIRED, description = "In words, such as: user app, client-id loader.")
            String label,

            @Schema(requiredMode = REQUIRED, description = "Kafka's limit names and their values.")
            Map<String, Double> limits) {}

    public record QuotaPage(
            @Schema(requiredMode = REQUIRED) List<QuotaView> items,

            @Schema(requiredMode = REQUIRED, description = "True when more quotas exist than are listed.")
            boolean truncated) {}

    public record QuotaChangeRequest(
            @Schema(requiredMode = REQUIRED) List<EntityPart> entity,

            @Schema(description = "Limits to set, by Kafka's limit name.")
            Map<String, Double> set,

            @Schema(description = "Limits to remove.") List<String> remove,

            @Schema(description = "The preview's etag; required to apply.")
            String etag) {}

    public record QuotaChangeRow(
            @Schema(requiredMode = REQUIRED) String key,
            @Schema(nullable = true) Double before,

            @Schema(nullable = true, description = "Null when the limit is removed.")
            Double after,

            @Schema(nullable = true, description = "The broker's reason, when it refused this limit.")
            String error) {}

    /** The effective limit one entity has after the change, and the rule it now comes from. */
    public record AffectedQuota(
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(requiredMode = REQUIRED) String key,
            @Schema(nullable = true) Double before,

            @Schema(nullable = true, description = "Null when nothing limits it any more.")
            Double after,

            @Schema(nullable = true, description = "The entity whose rule decides it after the change.")
            String from) {}

    public record QuotaPreviewView(
            @Schema(requiredMode = REQUIRED) List<QuotaChangeRow> changes,
            @Schema(requiredMode = REQUIRED) List<AffectedQuota> affected,

            @Schema(
                    nullable = true,
                    description = "How many entities the change reaches; null when the cluster cannot list them.")
            Long affectedCount,

            @Schema(nullable = true, description = "Why affectedCount is null.")
            String affectedNote,

            @Schema(requiredMode = REQUIRED) List<String> words,

            @Schema(requiredMode = REQUIRED, description = "True when a limit gets lower or is removed.")
            boolean lowers,

            @Schema(requiredMode = REQUIRED) boolean valid,

            @Schema(requiredMode = REQUIRED, description = "The broker's refusals, in its words.")
            List<String> errors,

            @Schema(requiredMode = REQUIRED) String etag) {}
}
