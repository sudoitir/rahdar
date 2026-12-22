import { useState } from 'react';
import { Button } from '@mantine/core';

import { featureGate } from '../../kernel/auth/featureGate.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import type { SlotProps } from '../../kernel/slots.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import type { BulkOperation } from './api.ts';
import { BulkPreviewDialog } from './BulkPreviewDialog.tsx';
import { OPERATIONS } from './words.ts';

const ORDER: BulkOperation[] = ['PAUSE', 'RESUME', 'PURGE', 'DELETE'];

const NOTHING_SELECTED: GateVerdict = {
  kind: 'blocked',
  reason: 'No subscriptions are selected. Select subscriptions in the grid, or select all matching the filter.',
};

/**
 * The bulk actions over the subscriptions screen's selection (`subscriptions.selection`). Each is gated on the
 * permission of the single-subscription command it applies, and opens its preview; nothing acts from here.
 */
export function BulkActionBar({ clusterId, selection, count, clear }: Readonly<SlotProps['subscriptions.selection']>) {
  const { canAnywhere, loading } = useCan();
  const manage = useClusterFeature(clusterId, FEATURE.subscriptionsManage);
  const purge = useClusterFeature(clusterId, FEATURE.messagesPurge);
  // The dialog stays mounted and is opened and closed, so the modal hands focus back to the button
  // that opened it.
  const [operation, setOperation] = useState<BulkOperation>('PAUSE');
  const [opened, setOpened] = useState(false);

  const press = (each: BulkOperation) => {
    setOperation(each);
    setOpened(true);
  };
  const empty = count === 0;
  const verdicts = ORDER.map((each) => {
    const op = OPERATIONS[each];
    // What the cluster cannot do is not offered. A purge changes messages, not the subscription, so it has a feature of its own.
    const permitted = featureGate(
      each === 'PURGE' ? purge : manage,
      canAnywhere(op.permission, clusterId),
      op.permissionLabel,
      { loading },
    );
    return { each, op, permitted };
  }).filter((v) => v.permitted !== null);

  return (
    <>
      {empty ? (
        // An empty selection is the one reason every control here cannot act, so it is said once, not beside each.
        <PermissionGate verdict={NOTHING_SELECTED} what="these actions">
          {verdicts.map(({ each, op }) => (
            <Button key={each} size="xs" variant="default" disabled>
              {op.destructive ? `${op.verb}…` : op.verb}
            </Button>
          ))}
        </PermissionGate>
      ) : null}
      {empty
        ? null
        : verdicts.map(({ each, op, permitted }) => (
            <PermissionGate key={each} verdict={permitted!} what={`${op.gerund} these subscriptions`}>
              <Button size="xs" variant="default" disabled={permitted!.kind === 'blocked'} onClick={() => press(each)}>
                {op.destructive ? `${op.verb}…` : op.verb}
              </Button>
            </PermissionGate>
          ))}
      <BulkPreviewDialog
        clusterId={clusterId}
        operation={operation}
        selection={selection}
        opened={opened}
        onClose={() => setOpened(false)}
        onStarted={clear}
      />
    </>
  );
}
