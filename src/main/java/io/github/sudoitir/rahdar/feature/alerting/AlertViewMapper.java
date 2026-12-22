package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ChannelHealthView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.NotificationChannelView;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Hand-written, not MapStruct (ADR-0014's escape hatch, per {@code QueueViewMapper}):
 * {@link AlertRuleView} needs a rule's bound channel ids alongside its own
 * columns, which a generated one-entity-to-one-record mapper cannot aggregate.
 */
@Component
public class AlertViewMapper {

    public AlertRuleView rule(AlertRuleEntity e, List<UUID> channelIds, boolean sourceAvailable) {
        return new AlertRuleView(
                e.getId(),
                e.getClusterId(),
                e.getName(),
                e.getKind(),
                e.getMetric(),
                e.getComparator(),
                e.getThreshold(),
                e.getStateCondition(),
                e.getForSeconds(),
                e.getSeverity(),
                e.getScope(),
                e.isEnabled(),
                channelIds,
                sourceAvailable,
                e.getCreatedAt(),
                e.getUpdatedAt(),
                e.getRunbookUrl());
    }

    public AlertFiringView firing(AlertFiringEntity e, String ruleName) {
        return new AlertFiringView(
                e.getSeq(),
                e.getRuleId(),
                e.getClusterId(),
                ruleName != null ? ruleName : nameKept(e.getRuleName()),
                e.getSubjectKey(),
                e.getSeverity(),
                e.getValue(),
                e.getStartedAt(),
                e.getResolvedAt(),
                e.getAcknowledgedAt(),
                e.getAcknowledgedBy(),
                e.getClosedBecause(),
                e.getHeldSince());
    }

    /** The name a firing kept of its rule; one from before names were kept has none once its rule is gone. */
    static String nameKept(String name) {
        return name != null ? name : "A deleted rule";
    }

    public NotificationChannelView channel(NotificationChannelEntity e, long boundRuleCount, ChannelHealthView health) {
        return new NotificationChannelView(
                e.getId(),
                e.getName(),
                e.getKind(),
                e.getConfig(),
                e.isEnabled(),
                e.getSealed() != null,
                boundRuleCount,
                health);
    }
}
