import { featureGate } from '../../kernel/auth/featureGate.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import type { ConfigDeclarationView } from './api.ts';
import { APPLY_PERMISSION_LABEL } from './ReviewApplyDrawer.tsx';
import { CONFIG_MANAGED_REASON } from './words.ts';

const WRITE_PERMISSION_LABEL = 'Edit declared configuration';

/** Applying is blocked when the file owns the configuration, or while nothing is declared. */
function applyGateFor(declaration: ConfigDeclarationView | undefined, applyPermission: GateVerdict): GateVerdict {
  if (declaration?.applyMode === 'CONFIG_MANAGED') return { kind: 'blocked', reason: CONFIG_MANAGED_REASON };
  if (!declaration?.declared) {
    return {
      kind: 'blocked',
      reason: 'Nothing is declared yet. Adopt from the cluster, import broker.xml or add an entry first.',
    };
  }
  return applyPermission;
}

/**
 * Whether the declaration may be edited and applied, and why not. The Configuration screen and
 * the routing builder both offer both, so the reasons are decided once.
 */
export function useDeclarationGates(
  clusterId: string,
  /** Absent while the declaration loads; apply is then blocked on it, and nothing offers it yet. */
  declaration: ConfigDeclarationView | undefined,
): {
  /** Grants still loading count as allowed: the server is the enforcement point. */
  canWrite: boolean;
  writeGate: GateVerdict;
  /** `null` when the cluster cannot apply changes (its account may not write), so no control offers it. */
  applyGate: GateVerdict | null;
} {
  const { can, loading } = useCan();
  const status = useClusterFeature(clusterId, FEATURE.artemisConfigurationApply);

  const writeGate = permissionGate(can('config:write', clusterId), WRITE_PERMISSION_LABEL, { loading });
  const applyPermission = featureGate(status, can('config:apply', clusterId), APPLY_PERMISSION_LABEL, { loading });
  const applyGate = applyPermission ? applyGateFor(declaration, applyPermission) : null;

  return { canWrite: loading || can('config:write', clusterId), writeGate, applyGate };
}
