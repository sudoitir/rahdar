export type GateVerdict =
  | {
      kind: 'allowed';
      uncertain: boolean;
      /** What is not established, when it is not the usual "not yet proven on this connection"; said under a menu label. */
      note?: string;
    }
  | {
      kind: 'blocked';
      reason: string;
      /** Where the reader learns more or changes it, shown after the reason. */
      link?: { label: string; to: string };
    };

/** What a permission is held on: one cluster, or Rahdar itself. */
export type GateScope = 'cluster' | 'installation';

/** What is known of a refusal on one subscription or destination: the permission, and who owns it, to say who can grant it. */
export interface ResourceDenial {
  permission: string;
  noun: 'subscription' | 'destination';
  /** The name of the team that owns the resource; none when no team does. */
  owner?: string | null;
}

export interface GateOptions {
  /** True while the caller's grants are still being fetched. */
  loading?: boolean;
  /** What the permission is held on, so the reason names the right place; the usual one is `cluster`. */
  scope?: GateScope;
  /** Given for a control on one subscription or destination the caller can see: the reason then names the permission and whom to ask. */
  denial?: ResourceDenial;
  /** The cluster has not yet shown it can do this (ADR-0049 D5): offered, with the first attempt settling it. */
  uncertain?: boolean;
}

/**
 * Whether a control the cluster can do may act, and why not when it may not. Only the caller's own permission decides
 * here: what the cluster cannot do is not offered at all (ADR-0258), so a control that reaches this has already passed
 * that, and the verdict only says whether the permission is held. The server is the enforcement point; this explains,
 * and never hides.
 *
 * <p>`scope` is what the permission is held on, so the reason names the right place: `cluster` for an action on one
 * cluster (the usual one), `installation` for one on Rahdar itself, such as its settings, users or plugins.
 */
export function permissionGate(
  permitted: boolean,
  permissionLabel: string,
  { loading = false, scope = 'cluster', denial, uncertain = false }: GateOptions = {},
): GateVerdict {
  // Nothing is known yet. Saying "you do not have permission" here would be a claim about the operator that has not been
  // checked, and it would flash on every render before settling. The server is the enforcement point either way, so the
  // honest interim answer is to offer the control.
  if (loading) {
    return { kind: 'allowed', uncertain: false };
  }
  if (!permitted && denial) {
    const ask = denial.owner ? `Ask an admin of team ${denial.owner}.` : 'Ask a platform administrator.';
    return {
      kind: 'blocked',
      reason: `You do not have the "${permissionLabel}" permission (${denial.permission}) on this ${denial.noun}. ${ask}`,
    };
  }
  if (!permitted) {
    return {
      kind: 'blocked',
      reason: `You do not have the "${permissionLabel}" permission on this ${scope}. An administrator can grant it in Settings → Roles.`,
    };
  }
  return { kind: 'allowed', uncertain };
}
