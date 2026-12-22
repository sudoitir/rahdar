package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertDetailView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertNoteView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertSubjectView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * One alert: what the person it woke needs to read, and what they answer. An answer is about the alert and changes
 * nothing it watches; it is audited without its text, which is the alert's to keep.
 */
@Service
@RequiredArgsConstructor
public class AlertAnswers {

    private static final String AUDIT_TARGET = "ALERT";
    private static final String NOTE = "NOTE";
    private static final String ACKNOWLEDGED = "ACKNOWLEDGED";
    private static final String RELEASED = "RELEASED";

    private final AlertFiringRepository firings;
    private final AlertRuleRepository rules;
    private final AlertRuleService ruleService;
    private final AlertViewMapper mapper;
    private final AlertPayloads payloads;
    private final ClusterAccessGuard clusterAccess;
    private final PermissionResolver permissions;
    private final TeamIndex teams;
    private final ClusterDirectory clusters;
    private final ActorResolver actors;
    private final AuditService audit;
    private final AuditedChange changes;
    private final SseHub hub;
    private final JdbcClient jdbc;

    public AlertDetailView detail(long seq) {
        AlertFiringEntity alert = visible(seq);
        AlertRuleEntity rule = rules.findById(alert.getRuleId()).orElse(null);
        String ruleName = rule == null ? null : rule.getName();
        AlertSubject subject = AlertSubject.of(alert.getSubjectKey());
        AlertRuleView ruleView = rule == null ? null : ruleService.viewOf(rule);
        return new AlertDetailView(
                mapper.firing(alert, ruleName),
                new AlertSubjectView(
                        payloads.labelOf(alert.getClusterId(), alert.getSubjectKey()),
                        subject.subscription(),
                        subject.nodeId()),
                ruleView,
                ownerOf(alert.getClusterId(), subject.subscription()),
                notes(seq),
                firings
                        .findFirst5ByRuleIdAndSubjectKeyAndSeqLessThanOrderBySeqDesc(
                                alert.getRuleId(), alert.getSubjectKey(), seq)
                        .stream()
                        .map(f -> mapper.firing(f, ruleName))
                        .toList());
    }

    /** Says who has it. Somebody else's acknowledgement is taken over, which the notes show. */
    public AlertDetailView acknowledge(long seq, String note) {
        answer(seq, "ACKNOWLEDGE_ALERT", actor -> {
            firing(jdbc.sql("""
                    UPDATE alert_firing SET acknowledged_at = now(), acknowledged_by = ?
                     WHERE seq = ? AND resolved_at IS NULL
                    """).params(actor, seq).update());
            write(seq, ACKNOWLEDGED, actor, note);
        });
        return detail(seq);
    }

    /** Gives it back: nobody has it. */
    public AlertDetailView release(long seq) {
        answer(seq, "RELEASE_ALERT", actor -> {
            firing(jdbc.sql("""
                    UPDATE alert_firing SET acknowledged_at = NULL, acknowledged_by = NULL
                     WHERE seq = ? AND resolved_at IS NULL
                    """).params(seq).update());
            write(seq, RELEASED, actor, null);
        });
        return detail(seq);
    }

    /** Adds a note, also to an alert that has ended: what was found is often written down afterwards. */
    public AlertDetailView note(long seq, String text) {
        answer(seq, "NOTE_ALERT", actor -> write(seq, NOTE, actor, text));
        return detail(seq);
    }

    private interface Answer {
        void as(String actor);
    }

    private void answer(long seq, String action, Answer answer) {
        AlertFiringEntity alert = visible(seq);
        UUID clusterId = alert.getClusterId();
        // The caller has read the alert, so a refusal says what is missing and hides nothing.
        if (clusterId == null
                ? !permissions.can(AlertPermissions.ALERT_WRITE)
                : !clusterAccess.holds(clusterId, AlertPermissions.ALERT_WRITE)) {
            throw new ResourceForbiddenException(
                    AlertPermissions.ALERT_WRITE,
                    "alert",
                    String.valueOf(seq),
                    "Answering this alert needs the " + AlertPermissions.ALERT_WRITE + " permission "
                            + (clusterId == null ? "installation-wide." : "on its cluster."));
        }
        Actor actor = actors.resolve();
        AuditEvent event = audit.begin(
                actor,
                action,
                AUDIT_TARGET,
                rules.findById(alert.getRuleId())
                        .map(AlertRuleEntity::getName)
                        .orElseGet(() -> AlertViewMapper.nameKept(alert.getRuleName())),
                clusterId,
                null,
                Map.of("alert", seq, "subject", alert.getSubjectKey()),
                false);
        changes.run(event, () -> {
            answer.as(actor.displayName());
            return seq;
        });
        if (clusterId != null) {
            hub.publish(clusterId, "alerts");
        } else {
            clusters.clusters().forEach(c -> hub.publish(c.getId(), "alerts"));
        }
    }

    private static void firing(int updated) {
        if (updated == 0) {
            throw new ConflictException(AlertingProblems.ALERT_ENDED, "This alert has ended.");
        }
    }

    private void write(long seq, String kind, String author, String text) {
        jdbc.sql("INSERT INTO alert_note (firing_seq, kind, author, body) VALUES (?, ?, ?, ?)")
                .params(seq, kind, author, text == null || text.isBlank() ? null : text.strip())
                .update();
    }

    private List<AlertNoteView> notes(long seq) {
        return jdbc.sql("SELECT id, ts, kind, author, body FROM alert_note WHERE firing_seq = ? ORDER BY id")
                .params(seq)
                .query((rs, _) -> new AlertNoteView(
                        rs.getLong("id"),
                        rs.getObject("ts", OffsetDateTime.class).toInstant(),
                        rs.getString("kind"),
                        rs.getString("author"),
                        rs.getString("body")))
                .list();
    }

    /**
     * The alert, for a caller who sees it in its list, and otherwise the same answer as for one that never was: its
     * number must not tell that there is an alert, or a cluster.
     */
    private AlertFiringEntity visible(long seq) {
        return firings.findById(seq).filter(this::mayRead).orElseThrow(() -> new NotFoundException("Alert", seq));
    }

    private boolean mayRead(AlertFiringEntity alert) {
        UUID clusterId = alert.getClusterId();
        if (clusterId == null) {
            return permissions.can(AlertPermissions.ALERT_READ);
        }
        if (!clusterAccess.holds(clusterId, AlertPermissions.ALERT_READ)) {
            return false;
        }
        return clusterAccess.holds(clusterId, Permissions.SUBSCRIPTION_READ)
                || rules.findById(alert.getRuleId())
                        .filter(rule -> ruleService.seen(clusterId, rule))
                        .isPresent();
    }

    private String ownerOf(UUID clusterId, String subscription) {
        return clusterId == null || subscription == null
                ? null
                : teams.ownerTeamOf(clusterId, ResourceRef.subscription(subscription))
                        .map(TeamRef::name)
                        .orElse(null);
    }
}
