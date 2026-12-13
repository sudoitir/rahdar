package io.github.sudoitir.rahdar.feature.brokerconfig;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of declared broker configuration, drift and apply (ADR-0260). */
public final class BrokerConfigProblems {

    public static final ProblemType CONFIG_INVALID = ProblemType.define(
            "config-invalid",
            "The declaration is invalid",
            "The declared configuration cannot be saved or applied. The errors property lists each problem with its field path; fix them and save again.",
            BAD_REQUEST);

    public static final ProblemType HAZARD_NOT_ACKNOWLEDGED = ProblemType.define(
            "hazard-not-acknowledged",
            "Hazards not acknowledged",
            "A real apply needs every high hazard of the plan acknowledged, and some were not. The missing property lists them; acknowledge each and apply again.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType APPLY_IN_PROGRESS = ProblemType.define(
            "apply-in-progress",
            "Conflict",
            "A configuration apply is running on this cluster. Wait for it to finish, then retry.",
            CONFLICT);

    public static final ProblemType EVALUATION_IN_PROGRESS = ProblemType.define(
            "evaluation-in-progress",
            "Conflict",
            "An evaluation of this cluster is already running. Its result appears when it finishes.",
            CONFLICT);

    public static final ProblemType NO_DECLARATION = ProblemType.define(
            "no-declaration", "Conflict", "The cluster has no declared configuration yet. Declare it first.", CONFLICT);

    public static final ProblemType STALE_REVISION = ProblemType.define(
            "stale-revision",
            "Conflict",
            "The revision sent is not the current one, because the declaration was saved meanwhile. Reload it, then apply or edit again.",
            CONFLICT);

    public static final ProblemType CONFIG_MANAGED = ProblemType.define(
            "config-managed",
            "Conflict",
            "The cluster's configuration is managed outside Rahdar, so Rahdar will not write to it. Export the broker.xml fragment and deploy it yourself, or switch the cluster to Rahdar-managed.",
            CONFLICT);

    public static final ProblemType PLAN_CHANGED = ProblemType.define(
            "plan-changed",
            "Conflict",
            "The cluster changed since the preview, so the plan is no longer the one that was confirmed. Preview again.",
            CONFLICT);

    public static final ProblemType TARGET_NOT_LIVE = ProblemType.define(
            "target-not-live",
            "Conflict",
            "A node the plan targets is no longer live. The cluster moved since the preview; preview again.",
            CONFLICT);

    public static final ProblemType CLUSTER_UNSTABLE = ProblemType.define(
            "cluster-unstable",
            "Conflict",
            "The cluster is in split-brain, so which node is authoritative is not settled and a setting could land on the member that loses. Resolve the split first.",
            CONFLICT);

    public static final ProblemType ADOPTION_UNCONFIRMED = ProblemType.define(
            "adoption-unconfirmed",
            "Conflict",
            "Adopting the document closes open drift findings without writing to any broker, and that needs confirming with the cluster's name. Send the confirmation.",
            CONFLICT);

    public static final ProblemType NOTHING_TO_DECLARE = ProblemType.define(
            "nothing-to-declare",
            "Conflict",
            "None of the cluster's capability gaps can be closed from the declaration. The remaining ones need a broker.xml edit and a restart.",
            CONFLICT);

    public static final ProblemType ROLES_REQUIRED = ProblemType.define(
            "roles-required",
            "Conflict",
            "A security setting would grant nobody anything. Name at least one role before declaring it.",
            CONFLICT);

    private BrokerConfigProblems() {}
}
