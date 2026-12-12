import { featureGate } from '../../kernel/auth/featureGate.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import type { GateVerdict } from '../../ui/permissionGate.ts';

/** Whether diverts may be changed on this cluster, and why not; `null` when the cluster cannot, so it is not offered. */
export function useDivertWriteGate(clusterId: string): GateVerdict | null {
  const { can, loading } = useCan();
  const status = useClusterFeature(clusterId, FEATURE.routingManage);
  return featureGate(status, can('route:write', clusterId), 'Create and delete diverts', { loading });
}
