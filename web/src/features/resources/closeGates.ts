import { kindOf } from '../../kernel/api/resourceId.ts';
import { featureGate } from '../../kernel/auth/featureGate.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { useKindVerbRefusal } from '../../kernel/auth/kindVerbs.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import type { ConnectionCloseKind } from './api.ts';

const PERMISSION_LABEL = "Close client connections, channels and an destination's consumers";

type NodeKind = Exclude<ConnectionCloseKind, 'destination-consumers'>;

const NOUN: Record<NodeKind, string> = {
  connection: 'connection',
  channel: 'channel',
  consumer: "consumer's connection",
};

/**
 * Whether a close may be attempted on this target, and why not. A row the broker gave no
 * identifier for has nothing to aim at; the control still shows, with the reason — a missing
 * button would read as "Rahdar cannot close connections" rather than "this row cannot be
 * destinationed".
 */
export function useCloseGate(clusterId: string, kind: NodeKind, targetId: string): GateVerdict | null {
  const refusal = useKindVerbRefusal(clusterId, targetId ? kindOf(targetId) : undefined, 'close');
  const { can, loading } = useCan();
  const status = useClusterFeature(clusterId, FEATURE.connectionsClose);
  const permitted = featureGate(status, can('connection:close', clusterId), PERMISSION_LABEL, { loading });
  // What the cluster cannot do is not offered (ADR-0258); a kind whose system cannot close it is one such thing.
  if (refusal || permitted === null) return null;
  return targetId
    ? permitted
    : {
        kind: 'blocked',
        reason: `This broker reported no identifier for this ${NOUN[kind]}, so there is nothing to aim a close at.`,
      };
}

/** Whether closing an destination's consumers may be attempted, and why not; `null` when the cluster cannot. */
export function useCloseDestinationGate(clusterId: string, kindId?: string): GateVerdict | null {
  const refusal = useKindVerbRefusal(clusterId, kindId, 'close');
  const { can, loading } = useCan();
  const status = useClusterFeature(clusterId, FEATURE.connectionsClose);
  return refusal ? null : featureGate(status, can('connection:close', clusterId), PERMISSION_LABEL, { loading });
}
