package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.plugin.PluginInstallStatus;
import io.github.sudoitir.rahdar.kernel.plugin.PluginStatusChanged;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ends held requests nobody will finish (ADR-0180): those past their expiry or run deadline, those whose provider was
 * removed, those of a cluster that was deleted, and those whose running replica disappeared, which become {@code OUTCOME_UNKNOWN} and never run again. Each
 * batch is one transaction that skips rows another writer holds, and every time check is the database's. Expiry is
 * exact even when the job is late, because the vote and the claim check the time themselves.
 */
@Component
@Slf4j
public class HeldMaintenance {

    static final int BATCH = 100;

    private static final String DESIRED_ACTIVE = PluginInstallStatus.desiredActiveDbValues().stream()
            .map(status -> "'" + status + "'")
            .collect(Collectors.joining(", "));

    /**
     * Open and not yet running, of a provider that is no longer meant to run. The built-in provider has no install row
     * and is never gone: what it held waits for it, also while a plugin decides. Turning it off cancels its requests at
     * once ({@link #cancelBuiltIn}), and {@link #endWhatNobodyDecides} what that missed.
     */
    private static final String PROVIDER_GONE = "state IN ('HELD', 'APPROVED') AND provider_id <> '"
            + BuiltInApprovalProvider.ID + "' AND provider_id NOT IN (SELECT id FROM plugin_install WHERE"
            + " approval_provider AND status IN (" + DESIRED_ACTIVE + "))";

    /** Open and not yet running, for an operation of a plugin that is no longer meant to run. */
    private static final String PLUGIN_GONE = "state IN ('HELD', 'APPROVED') AND position(':' IN type) > 0 AND"
            + " split_part(type, ':', 1) NOT IN (SELECT id FROM plugin_install WHERE status IN (" + DESIRED_ACTIVE
            + "))";

    /** Open and not yet running, of a cluster that has been deleted. */
    private static final String CLUSTER_GONE =
            "state IN ('HELD', 'APPROVED') AND cluster_id IS NOT NULL AND cluster_id NOT IN (SELECT id FROM any_cluster)";

    static final String CLUSTER_DELETED = "The cluster was deleted, so this request was cancelled.";

    /**
     * Stable, word for word: it is stored with the request and in its event ({@code HeldEvent.detail}), and an approval
     * plugin may recognise by it what was cancelled because the plugin itself was disabled.
     */
    static final String PROVIDER_REMOVED = "The approval provider was removed, so this request was cancelled.";

    static final String PLUGIN_REMOVED = "The plugin this request depended on was removed, so it was cancelled.";

    static final String APPROVALS_OFF =
            "Approvals were turned off, so this request was cancelled. Make the change again if it is still needed.";

    /**
     * Held by the built-in provider, open, and not made just now: one that is a moment old may belong to a policy that is
     * only just there.
     */
    private static final String BUILT_IN_OPEN = "provider_id = '" + BuiltInApprovalProvider.ID
            + "' AND state IN ('HELD', 'APPROVED') AND requested_at < now() - interval '1 minute'";

    private final HeldStore store;
    private final ApprovalNotices notices;
    private final AuditService audit;
    private final ReplicaRegistry replicas;
    private final GateBounds bounds;
    private final ApprovalProviderRegistry providers;
    private final ApproverHeadcount access;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TransactionTemplate own;

    HeldMaintenance(
            HeldStore store,
            ApprovalNotices notices,
            AuditService audit,
            ReplicaRegistry replicas,
            GateBounds bounds,
            ApprovalProviderRegistry providers,
            ApproverHeadcount access,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactions) {
        this.store = store;
        this.notices = notices;
        this.audit = audit;
        this.replicas = replicas;
        this.bounds = bounds;
        this.providers = providers;
        this.access = access;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        this.own = new TransactionTemplate(transactions);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** The {@code approval-expiry} job: expiry, run deadlines, lost runs and orphans, each until none is left. */
    void sweep() {
        drain("state = 'HELD' AND expires_at <= now()", List.of(), HeldState.EXPIRED, "No one decided it in time.");
        drain(
                "state = 'APPROVED' AND run_deadline <= now()",
                List.of(),
                HeldState.EXPIRED,
                "It was approved but did not run before its run window closed.");
        String alive = replicas.aliveIds().stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}"));
        drain(
                "state = 'EXECUTING' AND claimed_at < now() - make_interval(secs => ?)"
                        + " AND NOT (claimed_by = ANY (?::uuid[]))",
                List.of(bounds.runLease().toSeconds(), alive),
                HeldState.OUTCOME_UNKNOWN,
                "The Rahdar instance running it stopped before recording the outcome. It will not run again; check"
                        + " the audit log, then request it again if needed.");
        drain(PROVIDER_GONE, List.of(), HeldState.CANCELLED, PROVIDER_REMOVED);
        drain(PLUGIN_GONE, List.of(), HeldState.CANCELLED, PLUGIN_REMOVED);
        drain(CLUSTER_GONE, List.of(), HeldState.CANCELLED, CLUSTER_DELETED);
        endWhatNobodyDecides();
    }

    /**
     * Turning approvals off cancels what is open in the same transaction. A request that was being stored at that moment
     * is not seen by it, and nobody could decide it. Whether anybody decides is asked under the lock that a new policy
     * takes, and not being able to tell never counts as nobody.
     */
    private void endWhatNobodyDecides() {
        Boolean open = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM held_operation WHERE " + BUILT_IN_OPEN + ")", Boolean.class);
        if (!Boolean.TRUE.equals(open)) {
            return;
        }
        try {
            int ended;
            do {
                ended = tx.execute(status -> {
                    access.holdStill();
                    return providers.armed().isPresent()
                            ? 0
                            : endAll(BUILT_IN_OPEN, List.of(), HeldState.CANCELLED, APPROVALS_OFF)
                                    .size();
                });
            } while (ended == BATCH);
        } catch (ApprovalUnavailableException e) {
            log.warn("approval-gate kept the open requests of the policies: {}", e.getMessage());
        }
    }

    /** A cluster was deleted on any replica, once its transaction committed: its open requests end now. */
    @EventListener(condition = "#signal.kind() == 'cluster-deleted'")
    void onClusterDeleted(ReplicaSignal signal) {
        drain(CLUSTER_GONE, List.of(), HeldState.CANCELLED, CLUSTER_DELETED);
    }

    private void drain(String where, List<Object> args, HeldState to, String detail) {
        int ended;
        do {
            ended = tx.execute(status -> endAll(where, args, to, detail).size());
        } while (ended == BATCH);
    }

    /** Ends one batch in the caller's transaction, with each one's event and notices. */
    private List<HeldRow> endAll(String where, List<Object> args, HeldState to, String detail) {
        List<HeldRow> rows = store.endBatch(where, args, to, detail, BATCH);
        for (HeldRow row : rows) {
            store.event(row.id(), Executions.kindOf(to), null, null, detail);
        }
        notices.ended(rows);
        if (!rows.isEmpty()) {
            log.info("approval-gate ended {} request(s) as {}: {}", rows.size(), to, detail);
        }
        return rows;
    }

    /**
     * A plugin left the statuses where it is meant to run. Inside the transaction that removes it, every open request
     * its provider held, and every request for its own operations, is cancelled; if it was the provider, its removal is
     * audited. A request already running finishes; the sweep catches what a locked row made this miss.
     */
    @EventListener
    void onPluginStatusChanged(PluginStatusChanged changed) {
        if (changed.to().desiredActive()) {
            return;
        }
        // The events below belong to the caller's transaction and the audit event commits on its own, before it.
        own.executeWithoutResult(status -> store.settlePositions());
        String plugin = changed.pluginId();
        String ownTypes = plugin.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + ":%";
        int cancelled = cancelOpen("provider_id = ?", plugin, PROVIDER_REMOVED)
                + cancelOpen("type LIKE ?", ownTypes, PLUGIN_REMOVED);
        Boolean provider = jdbc
                .queryForList("SELECT approval_provider FROM plugin_install WHERE id = ?", Boolean.class, plugin)
                .stream()
                .findFirst()
                .orElse(false);
        if (Boolean.TRUE.equals(provider) || cancelled > 0) {
            AuditEvent event = audit.begin(
                    new Actor(changed.actor(), null, null, null),
                    "GATE_PROVIDER_REMOVED",
                    "PLUGIN",
                    plugin,
                    null,
                    null,
                    Map.of(
                            "from", changed.from().dbValue(),
                            "to", changed.to().dbValue(),
                            "cancelled", cancelled),
                    false);
            audit.succeed(event, cancelled);
            log.warn(
                    "approval-gate provider-removed plugin={} to={} by={} cancelled={}",
                    plugin,
                    changed.to().dbValue(),
                    changed.actor(),
                    cancelled);
        }
    }

    /**
     * Cancels every open request of the built-in provider, in the caller's transaction, which starts or stops its
     * holding. Unlike the sweep it waits for one that is being decided right now, so none is missed. A request that
     * already runs, such as the one for this very change, is left to finish. The audit event of the change has to be
     * committed before: the events written here may be the first after a PostgreSQL start, and would hold it back
     * (ADR-0296).
     *
     * @return how many were cancelled
     */
    public int cancelBuiltIn(String detail) {
        jdbc.query(
                "SELECT id FROM held_operation WHERE provider_id = ? AND state IN ('HELD', 'APPROVED') ORDER BY id"
                        + " FOR UPDATE",
                rs -> {},
                BuiltInApprovalProvider.ID);
        return cancelOpen("provider_id = ?", BuiltInApprovalProvider.ID, detail);
    }

    /** How many requests {@link #cancelBuiltIn} would cancel now. */
    public int openBuiltIn() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM held_operation WHERE provider_id = ? AND state IN ('HELD', 'APPROVED')",
                Integer.class,
                BuiltInApprovalProvider.ID);
    }

    /** Cancels every open request that matches, in the caller's transaction; how many. */
    private int cancelOpen(String where, String arg, String detail) {
        int cancelled = 0;
        int batch;
        do {
            batch = endAll("state IN ('HELD', 'APPROVED') AND " + where, List.of(arg), HeldState.CANCELLED, detail)
                    .size();
            cancelled += batch;
        } while (batch == BATCH);
        return cancelled;
    }
}
