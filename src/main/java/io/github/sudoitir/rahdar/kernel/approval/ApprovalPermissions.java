package io.github.sudoitir.rahdar.kernel.approval;

/**
 * The permissions of Rahdar's own approval policies (ADR-0297). No built-in role is given either of them: only a role
 * that holds everything, as the administrator's does, has them until someone grants them.
 */
public final class ApprovalPermissions {

    /** Approve or reject what a policy holds, on the cluster it is about. */
    public static final String DECIDE = "approval:decide";

    /** Read and change the policies, for the whole installation. */
    public static final String MANAGE = "approval:manage";

    private ApprovalPermissions() {}
}
