import { useSlot, type SlotEntry, type SlotName } from '../slots.ts';
import { featureStatus } from './useClusterFeature.ts';
import { useClusterKinds } from './useClusterSystem.ts';

/**
 * The contributions to a slot that apply to this cluster: those with no `feature`, and those whose feature the
 * cluster's ledger says it can do. While the ledger has not arrived, a contribution that names a feature is not
 * offered: a claim about what applies is made only once it is known (ADR-0258).
 */
export function useClusterSlot<K extends SlotName>(name: K, clusterId: string | undefined): SlotEntry<K>[] {
  const features = useClusterKinds(clusterId)?.features;
  return useSlot(name).filter((c) => !c.feature || featureStatus(features, c.feature).visible);
}
