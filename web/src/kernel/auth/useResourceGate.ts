import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import { useClusterFeature } from '../shell/useClusterFeature.ts';
import { useKindVerbRefusal } from './kindVerbs.ts';
import { useCan } from './useCan.ts';

/** What a row the server sent says about the caller: the actions allowed on it, and the team that owns it. */
export interface ResourceAccess {
  allowedActions: string[];
  ownerTeam?: { name: string } | null;
}

/**
 * The state of one control on one subscription or destination.
 *
 * <p>`hidden` when the cluster cannot do it (its feature, or a kind that lacks the verb: ADR-0258), and when the caller
 * cannot take the action anywhere on the cluster, which is not theirs to be offered. Otherwise the control is shown, and
 * `verdict` is blocked, with the permission and whom to ask, when this resource is one the action is not allowed on
 * (the row's `allowedActions`), or with the broker's refusal when it refuses the connection's account. Without a row the cluster-level answer decides. A feature not yet established leaves
 * the control enabled, with `uncertain`.
 */
export function useResourceGate(options: {
  clusterId: string;
  noun: 'subscription' | 'destination';
  permission: string;
  label: string;
  resource?: ResourceAccess;
  /** The resource's kind and the verb the control performs: a kind that lacks the verb hides the control. */
  kind?: { id: string | undefined; verb: string };
  /** The cluster feature the control needs (`FEATURE.messagesPurge`). */
  feature?: string;
  /** Something other than grants is still loading. */
  pending?: boolean;
}): { hidden: boolean; verdict: GateVerdict } {
  const { clusterId, noun, permission, label, resource, kind, feature, pending = false } = options;
  const refusal = useKindVerbRefusal(clusterId, kind?.id, kind?.verb ?? '');
  const status = useClusterFeature(clusterId, feature);
  const { can, canAnywhere, canOn, loading } = useCan();
  const permitted = resource ? canOn(permission, resource) : can(permission, clusterId);
  // What the cluster cannot do is not offered, and says why in Supported features, not here.
  if ((kind && refusal) || (feature !== undefined && status.known && !status.visible)) {
    return { hidden: true, verdict: refusal ?? { kind: 'allowed', uncertain: false } };
  }
  const verdict = permissionGate(permitted, label, {
    loading: loading || pending,
    denial: resource ? { permission, noun, owner: resource.ownerTeam?.name } : undefined,
    uncertain: status.uncertain,
  });
  return {
    hidden: !loading && !canAnywhere(permission, clusterId),
    verdict: verdict.kind === 'allowed' ? (status.refusal ?? verdict) : verdict,
  };
}
