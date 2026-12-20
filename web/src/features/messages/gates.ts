import { featureGate } from '../../kernel/auth/featureGate.ts';
import { useKindVerbRefusal } from '../../kernel/auth/kindVerbs.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { useSubscription, type SubscriptionView } from '../resources/index.ts';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import type { MessageActionKind } from './api.ts';

/**
 * Whether the caller may take a message operation here, and why not when they may not; `null` when the cluster cannot
 * do it, which is not offered (ADR-0258). Offered while grants and the cluster load. The permission is held on the
 * subscription or destination the screen is about, which the server checks; here it counts if it is held anywhere on the
 * cluster, so a team member is not locked out of their own subscription.
 */
export function useMessageGate(
  clusterId: string,
  permission: string,
  label: string,
  feature: string,
): GateVerdict | null {
  const { canAnywhere, loading } = useCan();
  const status = useClusterFeature(clusterId, feature);
  return featureGate(status, canAnywhere(permission, clusterId), label, { loading });
}

/** The permission each by-id or by-selector action needs, and how the permission is named to the operator. */
const ACTION_PERMISSION: Record<MessageActionKind, { permission: string; label: string }> = {
  move: { permission: 'message:move', label: 'Move or retry messages' },
  retry: { permission: 'message:move', label: 'Move or retry messages' },
  delete: { permission: 'message:delete', label: 'Delete or expire messages' },
  expire: { permission: 'message:delete', label: 'Delete or expire messages' },
};

/** The cluster feature each action needs. */
const ACTION_FEATURE: Record<MessageActionKind, string> = {
  move: FEATURE.messagesMove,
  retry: FEATURE.messagesMove,
  delete: FEATURE.messagesDelete,
  expire: FEATURE.messagesDelete,
};

/** The verb of a subscription's kind that each action needs from its system. */
const ACTION_VERB: Record<MessageActionKind, string> = {
  move: 'move-messages',
  retry: 'retry-messages',
  delete: 'delete-messages',
  expire: 'expire',
};

/**
 * Retry returns dead-lettered messages to where they came from, so it is blocked on a subscription the cluster says is
 * not a dead-letter subscription, with the reason. A subscription that is not known to be one, or not, is offered:
 * unknown is not unavailable, and the server refuses a retry that does not apply.
 */
function retryVerdict(gate: GateVerdict | null, subscription: SubscriptionView | undefined): GateVerdict | null {
  if (!gate || gate.kind === 'blocked' || !subscription) return gate;
  if (subscription.deadLetter === false) {
    return {
      kind: 'blocked',
      reason: `Retry returns dead-lettered messages to where they came from. ${subscription.name} is not a dead-letter subscription, so it holds none to retry.`,
    };
  }
  return subscription.deadLetter == null
    ? {
        kind: 'allowed',
        uncertain: true,
        note: 'Not established whether this is a dead-letter queue; the broker refuses a retry that does not apply.',
      }
    : gate;
}

/**
 * The gate for moving, retrying, deleting or expiring messages; `null` when the cluster, or the subscription's kind,
 * cannot do it. Retry also asks the subscription, when its id is given, whether it is a dead-letter subscription.
 */
export function useActionGate(
  clusterId: string,
  action: MessageActionKind,
  kindId?: string,
  subscriptionId?: string,
): GateVerdict | null {
  const { permission, label } = ACTION_PERMISSION[action];
  const refusal = useKindVerbRefusal(clusterId, kindId, ACTION_VERB[action]);
  const gate = useMessageGate(clusterId, permission, label, ACTION_FEATURE[action]);
  const { subscription } = useSubscription(clusterId, action === 'retry' ? subscriptionId : undefined);
  if (refusal) return null;
  return action === 'retry' ? retryVerdict(gate, subscription) : gate;
}
