import { IconArrowsShuffle, IconTransfer } from '@tabler/icons-react';

import { featureGate } from '../../kernel/auth/featureGate.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { featureStatus } from '../../kernel/shell/useClusterFeature.ts';
import { useCluster } from '../clusters/index.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import type { SlotProps } from '../../kernel/slots.ts';
import { ActionMenuItem } from '../../ui/ActionMenuItem.tsx';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import { endpointsOf, serving } from './nodes.ts';
import { TransferDialog } from './TransferDialog.tsx';

/** An empty selection is one more reason a control cannot act, explained like the others. */
function withSelection(gate: GateVerdict, total: number | null): GateVerdict {
  return gate.kind === 'allowed' && total === 0
    ? { kind: 'blocked', reason: 'There are no messages to transfer: the subscription is empty.' }
    : gate;
}

/**
 * "Transfer…" and "Redistribute to node…" in the messages screen's menu (`messages.selection`). Each opens its preview;
 * nothing acts from here. The host keeps the dialog, so it outlives the menu.
 */
export function TransferActions({
  clusterId,
  subscription,
  node,
  selection,
  total,
  clear,
  host,
}: Readonly<SlotProps['messages.selection']>) {
  const { canAnywhere, loading } = useCan();
  const cluster = useCluster(clusterId);
  const pending = loading || cluster.isPending;

  // Either mode will do here; the dialog gates each one on its own permission.
  const transferGate = withSelection(
    permissionGate(
      canAnywhere('message:move', clusterId) || canAnywhere('message:read', clusterId),
      'Browse messages',
      { loading: pending },
    ),
    total,
  );
  const live = endpointsOf(cluster.data?.topology).filter(serving).length;
  const moveStatus = featureStatus(cluster.data?.features, FEATURE.messagesMove, clusterId);
  const moveGate = featureGate(moveStatus, canAnywhere('message:move', clusterId), 'Move or retry messages', {
    loading: pending,
  });
  const redistributeGate =
    moveGate === null
      ? null
      : withSelection(
          moveGate.kind === 'allowed' && cluster.data && live < 2
            ? {
                kind: 'blocked',
                reason: `This cluster has ${live === 1 ? 'one live node' : 'no live node'}, so there is no other node to redistribute to.`,
              }
            : moveGate,
          total,
        );

  const open = (redistribute: boolean) =>
    host.open(TransferDialog, {
      clusterId,
      subscriptionName: subscription.name,
      node,
      selection,
      total,
      redistribute,
      onStarted: clear,
    });

  return (
    <>
      <ActionMenuItem
        label="Transfer…"
        icon={<IconTransfer size="1rem" aria-hidden />}
        verdict={transferGate}
        onExplain={(verdict) => host.explain(verdict, 'transferring these messages')}
        onSelect={() => open(false)}
      />
      {redistributeGate ? (
        <ActionMenuItem
          label="Redistribute to node…"
          icon={<IconArrowsShuffle size="1rem" aria-hidden />}
          verdict={redistributeGate}
          onExplain={(verdict) => host.explain(verdict, 'redistributing these messages')}
          onSelect={() => open(true)}
        />
      ) : null}
    </>
  );
}
