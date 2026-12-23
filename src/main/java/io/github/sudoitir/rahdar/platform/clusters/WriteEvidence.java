package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.platform.broker.BrokerCapabilities.CapabilityAssessment;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the writes Rahdar made have shown about a cluster's account (ADR-0049 D5, ADR-0294).
 *
 * <p>No probe writes to a broker to find out what the account may do, so the answer is remembered from the writes made
 * anyway. A success shows that the connection can change the broker at all. A refusal shows less: that the broker does not
 * let the account do that one thing, on the node that said so. So a refusal is kept for that node and the feature the write
 * acted through and says nothing about another, and a write of the feature that the node applies removes it. No record
 * means unknown, which offers the operation.
 *
 * <p>Only a refusal of the account may be recorded. An unreachable broker or a rejected argument says nothing about it.
 */
@Service
@RequiredArgsConstructor
public class WriteEvidence {

    private static final String AVAILABLE = "AVAILABLE";
    private static final String CLUSTER = "cluster";
    private static final String FEATURE = "feature";
    private static final String NODE = "node";

    /**
     * The connection's own accounts as they are stored now, digested; the stored secrets are encrypted. The table also
     * holds the accounts that declared bridges use on other brokers, which do not count.
     */
    private static final String ACCOUNT_OF = "(SELECT coalesce(encode(sha256(convert_to("
            + "string_agg(kind || ':' || coalesce(username, '') || ':' || encode(sealed, 'hex'), ',' ORDER BY kind),"
            + " 'UTF8')), 'hex'), '') FROM broker_credential"
            + " WHERE kind IN ('MANAGEMENT', 'DATA') AND cluster_id = ";

    /** {@link #ACCOUNT_OF} the cluster in the parameter {@code cluster}. */
    static final String ACCOUNT = ACCOUNT_OF + ":cluster)";

    /** {@link #ACCOUNT_OF} the cluster of each row of the ledger, which the query calls {@code l}. */
    static final String ACCOUNT_OF_LEDGER = ACCOUNT_OF + "l.cluster_id)";

    private final ClusterRepository clusters;
    private final NamedParameterJdbcTemplate jdbc;
    private final RahdarBus bus;

    /**
     * That a write has succeeded, or empty when none has. A stored {@code UNAVAILABLE} is the previous release's mark for
     * the whole cluster, which does not say what was refused, and counts as nothing known.
     */
    @Transactional(readOnly = true)
    public Optional<CapabilityAssessment> managementWrite(UUID clusterId) {
        return clusters.findById(clusterId)
                .filter(c -> AVAILABLE.equals(c.getManagementWriteStatus()))
                .map(c -> CapabilityAssessment.available(
                        c.getManagementWriteReason() + " Observed " + c.getManagementWriteObservedAt() + "."));
    }

    /**
     * The features the broker refuses the account, each with what it last said: those some serving node has refused. A
     * node known not to serve takes no writes, so after a failover its refusal waits until it serves again. A node that
     * crashed keeps its last known role, so it does not count either while its partner serves in its place. A refusal of
     * an account the connection no longer uses does not count: a replica of the previous release edits a connection
     * without removing it.
     */
    @Transactional(readOnly = true)
    public Map<String, String> refusals(UUID clusterId) {
        Map<String, String> out = new HashMap<>();
        jdbc.query(
                "SELECT r.feature, r.reason FROM cluster_feature_refusal r JOIN broker_node n ON n.id = r.node_id"
                        + " WHERE n.cluster_id = :cluster AND n.active IS DISTINCT FROM false"
                        + " AND NOT (n.last_error IS NOT NULL AND EXISTS (SELECT 1 FROM broker_node other"
                        + " WHERE other.cluster_id = n.cluster_id AND other.native_node_id = n.native_node_id"
                        + " AND other.id <> n.id AND other.active AND other.last_error IS NULL))"
                        + " AND r.account = " + ACCOUNT + " ORDER BY r.refused_at",
                Map.of(CLUSTER, clusterId),
                rs -> {
                    out.put(rs.getString(FEATURE), rs.getString("reason"));
                });
        return out;
    }

    /**
     * Records that {@code nodeId} applied a write through {@code feature}, which ends that node's refusal of it. A node
     * that was already in the requested state may not have been sent anything, so it does not belong here.
     *
     * <p>Runs in its own transaction, as a refusal does: what the broker answered stays true whatever the command around
     * it does next.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordWriteApplied(UUID clusterId, UUID nodeId, String feature) {
        boolean ended = jdbc.update(
                        "DELETE FROM cluster_feature_refusal WHERE node_id = :node AND feature = :feature",
                        Map.of(NODE, nodeId, FEATURE, feature))
                > 0;
        if (markWritable(clusterId) || ended) {
            changed(clusterId);
        }
    }

    /** Whether this is the first success on record. */
    private boolean markWritable(UUID clusterId) {
        return clusters.findById(clusterId)
                .filter(c -> !AVAILABLE.equals(c.getManagementWriteStatus()))
                .map(c -> {
                    c.recordManagementWriteSucceeded("A management write on this connection succeeded.");
                    return clusters.save(c);
                })
                .isPresent();
    }

    /**
     * Records that {@code nodeId} refused the account a write through {@code feature}. No other failure may come here.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordWriteRefused(UUID clusterId, UUID nodeId, String feature, String reason) {
        // Selected from the node, so one deleted meanwhile records nothing. The broker can quote the call it was sent.
        jdbc.update(
                "INSERT INTO cluster_feature_refusal (refused_at, feature, reason, account, node_id)"
                        + " SELECT now(), :feature, :reason, " + ACCOUNT + ", id FROM broker_node"
                        + " WHERE id = :node AND cluster_id = :cluster"
                        + " ON CONFLICT (node_id, feature) DO UPDATE SET refused_at = EXCLUDED.refused_at,"
                        + " reason = EXCLUDED.reason, account = EXCLUDED.account",
                Map.of(
                        CLUSTER,
                        clusterId,
                        NODE,
                        nodeId,
                        FEATURE,
                        feature,
                        "reason",
                        reason == null ? "" : SecretRedactor.redact(reason)));
        changed(clusterId);
    }

    /** Forgets the refusals, so each refused feature is unknown again and its next attempt settles it. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void forgetRefusals(UUID clusterId) {
        boolean some = deleteRefusals(clusterId);
        // The previous release, which may still run beside this one, reads its own mark.
        boolean marked = clusters.findById(clusterId)
                .filter(c -> c.getManagementWriteStatus() != null && !AVAILABLE.equals(c.getManagementWriteStatus()))
                .map(this::unmark)
                .isPresent();
        if (some || marked) {
            changed(clusterId);
        }
    }

    /** Forgets everything writes have shown: the connection or a node was edited, so it may be another account. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reset(UUID clusterId) {
        boolean some = deleteRefusals(clusterId);
        boolean marked = clusters.findById(clusterId)
                .filter(c -> c.getManagementWriteStatus() != null)
                .map(this::unmark)
                .isPresent();
        if (some || marked) {
            changed(clusterId);
        }
    }

    private boolean deleteRefusals(UUID clusterId) {
        return jdbc.update(
                        "DELETE FROM cluster_feature_refusal r USING broker_node n"
                                + " WHERE n.id = r.node_id AND n.cluster_id = :cluster",
                        Map.of(CLUSTER, clusterId))
                > 0;
    }

    private ClusterEntity unmark(ClusterEntity cluster) {
        cluster.resetManagementWrite();
        return clusters.save(cluster);
    }

    /** What a cluster can do has changed: the replica that owns it assesses its features again (ADR-0258). */
    private void changed(UUID clusterId) {
        bus.publish(new ReplicaSignal(CapabilityAssessments.SIGNAL, clusterId.toString()));
    }
}
