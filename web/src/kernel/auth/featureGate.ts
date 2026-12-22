import { permissionGate, type GateOptions, type GateVerdict } from '../../ui/permissionGate.ts';
import type { FeatureStatus } from '../shell/useClusterFeature.ts';

/**
 * The gate for a control that needs a cluster feature and a permission (ADR-0258): `null` when the cluster cannot do
 * the feature, which is not offered at all; otherwise the permission's verdict, enabled with the uncertainty stated while
 * the feature is not yet established. A feature the broker refuses the connection's account is blocked with that reason,
 * once the caller's own permission is not what stands in the way. While the cluster is still loading the control is offered, as while grants load:
 * a claim about what the cluster cannot do is made only once it is known.
 */
export function featureGate(
  status: FeatureStatus,
  permitted: boolean,
  permissionLabel: string,
  options: GateOptions = {},
): GateVerdict | null {
  if (status.known && !status.visible) return null;
  const verdict = permissionGate(permitted, permissionLabel, {
    ...options,
    uncertain: status.uncertain || options.uncertain,
  });
  return verdict.kind === 'allowed' ? (status.refusal ?? verdict) : verdict;
}

/** The first of several gates that blocks, else the first; `null` when any is not offered. */
export function firstBlockedOf(...gates: (GateVerdict | null)[]): GateVerdict | null {
  if (gates.some((g) => g === null)) return null;
  const real = gates as GateVerdict[];
  return real.find((g) => g.kind === 'blocked') ?? real[0] ?? { kind: 'allowed', uncertain: false };
}
