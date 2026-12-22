import { useEffect, useEffectEvent, useRef, useState } from 'react';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { Stack, Text } from '@mantine/core';
import { IconEraser } from '@tabler/icons-react';

import { useActionHost } from '../../kernel/actions/hostContext.ts';
import type { HostedDialogProps } from '../../kernel/actions/types.ts';
import type { ApiError } from '../../kernel/api/request.ts';
import { ActionMenuItem } from '../../ui/ActionMenuItem.tsx';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { IdentityBasisNote } from '../../ui/IdentityBasisNote.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { usePurgeSubscription, type DryRunView } from './api.ts';
import { useMessageGate } from './gates.ts';
import { announceFailure, announceResult, messageCount } from './outcomes.ts';
import { formatNumber } from '../../ui/number.ts';

const records = (n: number | null | undefined): string => {
  if (n == null || Number.isNaN(n)) return 'an unavailable number of records';
  const noun = n === 1 ? 'record' : 'records';
  return `${formatNumber(n)} ${noun}`;
};

/**
 * The system's own refusal of the purge, such as a group that still has members or is rebalancing (a 409
 * naming the cause): the purge cannot proceed until that changes, so the dialog says so and does not offer it.
 */
function refusal(failure: ApiError | null): failure is ApiError {
  return failure?.status === 409;
}

/**
 * What the dialog says before the purge can be armed: the estimate, or that it could not be taken.
 * An unavailable estimate is stated, never omitted: an absent number reads as zero, and the operator
 * must know the blast radius is unknown. The cap is overridden only where the operator was told the
 * number it is being overridden for, never on an unknown depth.
 */
function Consequence({
  subscriptionName,
  preview,
  failure,
  moves,
}: Readonly<{ subscriptionName: string; preview: DryRunView | null; failure: ApiError | null; moves: boolean }>) {
  if (refusal(failure)) {
    return (
      <Notice tone="warning" title="The system refuses this purge right now">
        {failure.message}
      </Notice>
    );
  }
  if (failure) {
    return (
      <Stack gap="sm">
        <Text size="sm">
          {moves
            ? `Rahdar could not take an estimate, so it cannot tell you how many records ${subscriptionName} would skip. No record is deleted; the group will not read the records it skips.`
            : `Rahdar could not take an estimate, so it cannot tell you how many messages purging ${subscriptionName} would destroy. The purge can still proceed. This cannot be undone. The broker's bulk safety cap still applies: if the depth turns out to be over it, the purge is refused.`}
        </Text>
        <ErrorState variant="inline" error={failure} />
      </Stack>
    );
  }
  if (!preview) return null;
  return (
    <Stack gap="sm">
      {moves ? (
        <Text size="sm">
          This moves the position of {subscriptionName} to the end of its log, skipping approximately{' '}
          {records(preview.skippedCount)} (point-in-time estimate). No record is deleted: the group will not read those
          records, and can be reset back. Records an open transaction still holds stay.
        </Text>
      ) : (
        <Text size="sm">
          This will remove approximately {messageCount(preview.affectedCount)} from {subscriptionName} (point-in-time
          estimate). This cannot be undone.
        </Text>
      )}
      <IdentityBasisNote basis={preview.identityBasis} />
      {preview.overCap ? (
        <Notice tone="warning" title="Over the safety cap">
          This would remove {formatNumber(preview.affectedCount)} messages, over the cap of {formatNumber(preview.cap)}.
          Confirming will override the cap for this operation, and the override is recorded in the audit log.
        </Notice>
      ) : null}
    </Stack>
  );
}

interface PurgeProps {
  clusterId: string;
  subscriptionName: string;
  node?: string;
  /** The purge of a log moves the group's position to the end and deletes no record. */
  moves?: boolean;
}

/**
 * Purge the whole subscription: the estimate first (the dialog is busy while it is taken), then a
 * held confirmation that states it and acts only when the button is pressed and held (ADR-0186).
 */
function PurgeDialog({
  clusterId,
  subscriptionName,
  node,
  moves = false,
  opened,
  onClose,
}: Readonly<PurgeProps & HostedDialogProps>) {
  const purge = usePurgeSubscription(clusterId, subscriptionName);
  // The whole preview, not just its count: the cap and whether the estimate is over it decide both
  // what the dialog says and whether the purge may override it.
  const [preview, setPreview] = useState<DryRunView | null>(null);
  const [failure, setFailure] = useState<ApiError | null>(null);
  const [estimated, setEstimated] = useState(false);
  const overCap = preview?.overCap ?? false;

  // Once for each time it is opened, however often React runs the effect: every estimate is a broker call and an audit row.
  const asked = useRef(false);
  const estimate = useEffectEvent(() => {
    if (asked.current) return;
    asked.current = true;
    purge.mutate(
      { node, dryRun: true },
      {
        onSuccess: (r) => setPreview('cap' in r ? r : null),
        onError: setFailure,
        onSettled: () => setEstimated(true),
      },
    );
  });
  useEffect(() => {
    if (opened) estimate();
  }, [opened]);

  let confirmLabel = overCap ? 'Purge anyway, over the cap' : 'Purge subscription';
  if (moves) confirmLabel = preview ? `Skip ${records(preview.skippedCount)}` : 'Skip the records';

  const confirm = () =>
    purge.mutate(
      { node, override: overCap },
      {
        onSuccess: (r) => {
          announceResult('purge', subscriptionName, r, preview?.affectedCount ?? 0);
          onClose();
        },
        onError: (e) => {
          // The system refuses it now (a group that began rebalancing after the estimate): its reason stays in
          // the dialog, which stays open and disabled, rather than passing in a toast.
          if (refusal(e)) setFailure(e);
          announceFailure('purge', `subscription "${subscriptionName}"`, e, onClose);
        },
      },
    );

  return (
    <ConfirmDialog
      opened={opened}
      onClose={onClose}
      title={moves ? `Skip the records of ${subscriptionName}` : `Purge subscription ${subscriptionName}`}
      consequence={
        estimated ? (
          <Consequence subscriptionName={subscriptionName} preview={preview} failure={failure} moves={moves} />
        ) : (
          `Counting what ${subscriptionName} holds…`
        )
      }
      confirmLabel={confirmLabel}
      tone="danger"
      blocked={refusal(failure) ? failure.message : undefined}
      pending={!estimated || purge.isPending}
      onConfirm={confirm}
    />
  );
}

/** "Purge subscription…" in the subscription's menu: visible whatever the operator may do, with the reason when they may not. */
export function PurgeSubscription(props: Readonly<PurgeProps>) {
  const host = useActionHost();
  const gate = useMessageGate(props.clusterId, 'subscription:purge', 'Purge subscriptions', FEATURE.messagesPurge);
  if (!gate) return null;
  return (
    <ActionMenuItem
      label="Purge subscription…"
      icon={<IconEraser size="1rem" aria-hidden />}
      tone="danger"
      verdict={gate}
      onExplain={(verdict) => host.explain(verdict, 'purging this subscription')}
      onSelect={() => host.open(PurgeDialog, props)}
    />
  );
}
