import { IconSend } from '@tabler/icons-react';

import type { ActionProps, DestinationTarget, HostedDialogProps } from '../../kernel/actions/types.ts';
import { useKindVerbRefusal } from '../../kernel/auth/kindVerbs.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { ActionMenuItem } from '../../ui/ActionMenuItem.tsx';
import { SendMessage, useMessageGate } from '../messages/index.ts';

function SendToDestinationDialog({
  opened,
  onClose,
  clusterId,
  target,
}: HostedDialogProps & { clusterId: string; target: DestinationTarget }) {
  return (
    <SendMessage
      clusterId={clusterId}
      subscriptionName={target.name}
      targetId={target.id}
      subject={`destination "${target.name}"`}
      opened={opened}
      onClose={onClose}
    />
  );
}

/**
 * "Send message…" on an ActiveMQ Classic topic's row: one message to the destination itself. The kind's own send verb
 * decides whether a row has it, so a queue never does. A caller without `message:send` sees it disabled, with the reason.
 */
export function SendToDestination({ clusterId, target, host }: Readonly<ActionProps<DestinationTarget>>) {
  const refusal = useKindVerbRefusal(clusterId, target.kind, 'send');
  const gate = useMessageGate(clusterId, 'message:send', 'Send messages', FEATURE.messagesSend);
  if (refusal || !gate) return null;
  return (
    <ActionMenuItem
      label="Send message…"
      icon={<IconSend size="1rem" aria-hidden />}
      verdict={gate}
      onExplain={(verdict) => host.explain(verdict, 'sending a message to this destination')}
      onSelect={() => host.open(SendToDestinationDialog, { clusterId, target })}
    />
  );
}
