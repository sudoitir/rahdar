import { useState } from 'react';
import { featureGate } from '../../kernel/auth/featureGate.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { Button, Group } from '@mantine/core';

import { useCan } from '../../kernel/auth/useCan.ts';
import type { SlotProps } from '../../kernel/slots.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { useSubscription } from '../resources/index.ts';
import type { LogPurpose, LogSelection } from './api.ts';
import { LogCopyDialog } from './LogCopyDialog.tsx';

/** The whole topic, or for a re-drive what the dead-letter topic has not yet been re-driven through: the server fills the bounds. */
const WHOLE_TOPIC: LogSelection = {
  ids: null,
  range: { partition: null, fromOffset: null, untilOffset: null, fromTime: null, untilTime: null },
  filter: null,
};

/** Reading the source is the right every copy needs first; the target's is checked in the dialog. */
function useReadGate(clusterId: string): GateVerdict | null {
  const { canAnywhere, loading } = useCan();
  const status = useClusterFeature(clusterId, FEATURE.messagesBrowse);
  return featureGate(status, canAnywhere('message:read', clusterId), 'Browse messages', { loading });
}

/**
 * "Copy to topic…" beside a topic's selection (`messages.selection`): the picked records, or the whole topic when
 * none is picked, to another topic of the same system, on this cluster or another. Nothing acts from here; the
 * dialog previews first. It stays mounted, so a closed modal hands focus back to the button that opened it.
 */
export function LogCopySelection({
  clusterId,
  subscription,
  records,
  clear,
}: Readonly<SlotProps['messages.selection']>) {
  const [opened, setOpened] = useState(false);
  const gate = useReadGate(clusterId);
  const topic = useSubscription(clusterId, subscription.id).subscription?.destination ?? subscription.id;
  const selection: LogSelection =
    records && records.length > 0
      ? { ids: records.map((r) => ({ partition: r.partition, offset: r.offset })), range: null, filter: null }
      : WHOLE_TOPIC;

  if (!gate) return null;
  return (
    <>
      <PermissionGate verdict={gate} what="copying these records">
        <Button size="xs" variant="light" disabled={gate.kind === 'blocked'} onClick={() => setOpened(true)}>
          Copy to topic…
        </Button>
      </PermissionGate>
      <LogCopyDialog
        clusterId={clusterId}
        topicId={topic}
        purpose="COPY"
        selection={selection}
        opened={opened}
        onClose={() => setOpened(false)}
        onStarted={clear}
      />
    </>
  );
}

/**
 * "Re-drive" and "Copy" on a Kafka dead-letter topic's row (`dead-letters.actions`). A re-drive sends the records
 * not yet re-driven back to the topics they came from; a copy sends the whole topic to a topic of the operator's
 * choice. Records are never removed from the dead-letter topic. The words carry no "…": in a pill that narrow it reads as
 * cut-off text, and neither button acts without the preview its dialog takes first.
 */
export function LogCopyDeadLetter({ clusterId, destination }: Readonly<SlotProps['dead-letters.actions']>) {
  const [open, setOpen] = useState<LogPurpose | null>(null);
  const gate = useReadGate(clusterId);
  if (!gate) return null;
  const blocked = gate.kind === 'blocked';

  return (
    <Group gap="xs" wrap="nowrap">
      <PermissionGate verdict={gate} what={`re-driving ${destination.name}`}>
        <Button
          size="compact-xs"
          variant="light"
          disabled={blocked}
          aria-label={`Re-drive ${destination.name}`}
          onClick={() => setOpen('REDRIVE')}
        >
          Re-drive
        </Button>
      </PermissionGate>
      <Button
        size="compact-xs"
        variant="default"
        disabled={blocked}
        aria-label={`Copy ${destination.name} to a topic`}
        onClick={() => setOpen('COPY')}
      >
        Copy
      </Button>
      {open ? (
        <LogCopyDialog
          clusterId={clusterId}
          topicId={destination.id}
          purpose={open}
          selection={WHOLE_TOPIC}
          opened
          onClose={() => setOpen(null)}
        />
      ) : null}
    </Group>
  );
}
