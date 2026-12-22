package io.github.sudoitir.rahdar.kernel.approval;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the approval gate: a held, denied or unavailable operation and the decisions on a held request (ADR-0260). */
public final class ApprovalProblems {

    public static final ProblemType OPERATION_DENIED = ProblemType.define(
            "operation-denied",
            "Not allowed",
            "The approval gate denied the operation outright, for example by policy. The detail gives the reason; the operation cannot be requested as it stands.",
            FORBIDDEN);

    public static final ProblemType APPROVAL_UNAVAILABLE = ProblemType.define(
            "approval-unavailable",
            "Approval unavailable",
            "The operation needs approval and the approval provider cannot take requests now, so it was not held and not run. Retry later or ask an administrator to check the provider.",
            SERVICE_UNAVAILABLE);

    public static final ProblemType APPROVER_QUORUM = ProblemType.define(
            "approver-quorum",
            "Too few approvers",
            "Fewer than two people could approve this request, so holding it would lock the gate. Give another user the approval permission first.",
            CONFLICT);

    public static final ProblemType APPROVAL_PROVIDER_DECIDES = ProblemType.define(
            "approval-provider-decides",
            "Another provider decides",
            "A plugin decides which changes need approval, so a built-in approval policy would hold nothing and was not created. The detail names the plugin. Change its policies, or disable it first.",
            CONFLICT);

    public static final ProblemType APPROVAL_RELEASES_DIFFER = ProblemType.define(
            "approval-releases-differ",
            "An older release still runs",
            "An instance of an older release does not know approval policies and would run changes without approval, so the first policy was not created, or the plugin that decides was not disabled. Finish the upgrade on every instance, then try again.",
            CONFLICT);

    public static final ProblemType APPROVAL_HAND_OVER_REFUSED = ProblemType.define(
            "approval-hand-over-refused",
            "Policies cannot be taken over",
            "Approval policies from a plugin or a file cannot be stored, or cannot take effect as they are. The detail names each policy and what is wrong with it. Correct them, or leave out the ones that cannot be taken.",
            CONFLICT);

    public static final ProblemType APPROVAL_UNHELD_UNCONFIRMED = ProblemType.define(
            "approval-unheld-unconfirmed",
            "Changes would run without approval",
            "Removing the plugin that decides about approvals would let changes run that are held now, because not all of its policies are taken over. Hand its policies over first, or send acceptUnheld=true to accept it.",
            CONFLICT);

    public static final ProblemType TOO_MANY_HELD_OPERATIONS = ProblemType.define(
            "too-many-held-operations",
            "Too many open requests",
            "The requester already has the most open approval requests allowed. Wait for one to be decided, cancel one, or ask an approver to decide.",
            TOO_MANY_REQUESTS);

    public static final ProblemType HELD_OPERATION_CLOSED = ProblemType.define(
            "held-operation-closed",
            "Conflict",
            "The request was already decided, cancelled or expired, so the action no longer applies. Open the request to see how it ended.",
            CONFLICT);

    public static final ProblemType HELD_OPERATION_CHANGED = ProblemType.define(
            "held-operation-changed",
            "Decision refused",
            "The request changed since the approver was shown it, so the decision was refused. Reload the request and decide again.",
            CONFLICT);

    public static final ProblemType DECISION_REASON_REQUIRED = ProblemType.define(
            "decision-reason-required",
            "Decision refused",
            "A rejection needs a reason, which the requester sees. Send a reason with the vote.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType VOTE_REFUSED = ProblemType.define(
            "vote-refused",
            "Decision refused",
            "Rahdar's approver rules or the approval provider do not let this user decide this request, for example the requester deciding their own. The detail gives the reason.",
            FORBIDDEN);

    private ApprovalProblems() {}
}
