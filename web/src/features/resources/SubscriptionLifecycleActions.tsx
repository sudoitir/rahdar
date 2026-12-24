import { useCallback, useEffect, useState } from 'react';
import { featureStatus } from '../../kernel/shell/useClusterFeature.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { Button, Checkbox, Group, Stack, Text } from '@mantine/core';

import { useCluster } from '../clusters/index.ts';
import {
  useDeleteSubscription,
  useSetSubscriptionPaused,
  type LifecycleOutcomeView,
  type SubscriptionView,
} from './api.ts';
import { useResourceGate } from '../../kernel/auth/useResourceGate.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { IdentityBasisNote } from '../../ui/IdentityBasisNote.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { appliedEverywhere } from '../../ui/nodeOutcome.ts';
import { NodeOutcomeSummary } from '../../ui/NodeOutcomeSummary.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { EditSubscriptionForm } from './EditSubscriptionForm.tsx';
import { formatNumber } from '../../ui/number.ts';

/**
 * Pause, resume, edit and delete for one subscription, across every live node.
 *
 * <p>Each action previews before it acts. The delete additionally requires a press and hold, because it destroys messages that no dry run can
 * bring back — and the confirmation names the nodes and the message count first,
 * so what is being agreed to is a real number rather than a warning adjective.
 */
export function SubscriptionLifecycleActions({
  clusterId,
  subscription,
  onClose,
}: Readonly<{
  clusterId: string;
  subscription: SubscriptionView;
  onClose: () => void;
}>) {
  const cluster = useCluster(clusterId);

  const [deleteOpen, setDeleteOpen] = useState(false);
  const [editOpen, setEditOpen] = useState(false);
  const [pauseOutcome, setPauseOutcome] = useState<LifecycleOutcomeView | null>(null);

  const setPaused = useSetSubscriptionPaused(clusterId, subscription.id);

  const base = {
    clusterId,
    noun: 'subscription',
    resource: subscription,
    feature: FEATURE.subscriptionsManage,
    pending: cluster.isPending,
  } as const;
  const pause = useResourceGate({
    ...base,
    permission: 'subscription:pause',
    label: 'Pause and resume subscriptions',
    kind: { id: subscription.kind, verb: 'pause' },
  });
  const update = useResourceGate({
    ...base,
    permission: 'subscription:update',
    label: "Change a subscription's configuration",
    kind: { id: subscription.kind, verb: 'update' },
  });
  const remove = useResourceGate({
    ...base,
    permission: 'subscription:delete',
    label: 'Destroy subscriptions and destinations',
    kind: { id: subscription.kind, verb: 'delete' },
  });
  const pauseGate = pause.verdict;
  const updateGate = update.verdict;
  const deleteGate = remove.verdict;

  // What the subscription runs, from the scrape snapshot the listing is built from — and,
  // until that catches up, what this screen just had the broker do. A pause applied
  // on every node but not yet swept showed a button still offering to pause, which
  // reads as an action that did nothing.
  const observedPaused = subscription.perNode.some((n) => n.paused);
  const appliedPaused = pauseOutcome?.nodes.every((n) => n.status === 'APPLIED')
    ? setPaused.variables?.paused
    : undefined;
  const paused = appliedPaused ?? observedPaused;
  const awaitingSweep = appliedPaused !== undefined && appliedPaused !== observedPaused;

  return (
    <Stack gap="xs">
      <Group gap="sm">
        {pause.hidden ? null : (
          <PermissionGate
            verdict={pauseGate}
            what={paused ? 'resuming this subscription' : 'pausing this subscription'}
          >
            <Button
              size="xs"
              variant="default"
              disabled={pauseGate.kind === 'blocked'}
              loading={setPaused.isPending}
              onClick={() => setPaused.mutate({ paused: !paused }, { onSuccess: setPauseOutcome })}
            >
              {paused ? 'Resume' : 'Pause'}
            </Button>
          </PermissionGate>
        )}

        {update.hidden ? null : (
          <PermissionGate verdict={updateGate} what="editing this subscription">
            <Button
              size="xs"
              variant="default"
              disabled={updateGate.kind === 'blocked'}
              onClick={() => setEditOpen(true)}
            >
              Edit
            </Button>
          </PermissionGate>
        )}

        {remove.hidden ? null : (
          <PermissionGate verdict={deleteGate} what="deleting this subscription">
            <Button
              size="xs"
              variant="danger"
              disabled={deleteGate.kind === 'blocked'}
              onClick={() => setDeleteOpen(true)}
            >
              Delete subscription
            </Button>
          </PermissionGate>
        )}
      </Group>

      {/* Stated once, next to the controls it qualifies, rather than as a banner
          the operator has already scrolled past. */}
      {featureStatus(cluster.data?.features, FEATURE.subscriptionsManage).uncertain ? (
        <Text size="xs" c="dimmed">
          Whether these work on this connection is unknown until the first management write.
        </Text>
      ) : null}

      <div aria-live="polite">
        {awaitingSweep ? (
          <Text size="xs" c="dimmed">
            {paused ? 'Paused' : 'Resumed'} on every live node. The list shows it after the next update.
          </Text>
        ) : null}
        {setPaused.isError ? <ErrorState error={setPaused.error} variant="inline" /> : null}
        {pauseOutcome ? <NodeOutcomeSummary outcome={pauseOutcome} /> : null}
      </div>

      <EditSubscriptionForm
        clusterId={clusterId}
        subscription={subscription}
        opened={editOpen}
        onClose={() => setEditOpen(false)}
      />

      <DeleteSubscriptionDialog
        clusterId={clusterId}
        subscription={subscription}
        opened={deleteOpen}
        onClose={() => setDeleteOpen(false)}
        onDeleted={onClose}
      />
    </Stack>
  );
}

/**
 * The destructive flow. Opens on a preview, so the held confirmation is armed
 * only once the operator has been shown the blast radius: which nodes, how many
 * messages will be destroyed on each, and which routes go with the subscription.
 *
 * <p>Disconnecting consumers is the operator's explicit choice (ADR-0084). Changing
 * it takes the preview again, so what is confirmed is always what was previewed. The result of
 * the delete replaces the confirmation, per node, so a partial delete is read before the dialog is
 * dismissed.
 */
export function DeleteSubscriptionDialog({
  clusterId,
  subscription,
  opened,
  onClose,
  onDeleted,
}: Readonly<{
  clusterId: string;
  subscription: SubscriptionView;
  opened: boolean;
  onClose: () => void;
  onDeleted: () => void;
}>) {
  const remove = useDeleteSubscription(clusterId, subscription.id);
  const forwardRoutes = useCluster(clusterId).data?.system?.id === 'artemis';
  const [preview, setPreview] = useState<LifecycleOutcomeView | null>(null);
  const [result, setResult] = useState<LifecycleOutcomeView | null>(null);
  const [previewFailed, setPreviewFailed] = useState<Error | null>(null);
  const [disconnectConsumers, setDisconnectConsumers] = useState(false);
  const { mutate } = remove;

  const takePreview = useCallback(
    (disconnect: boolean) => {
      setPreview(null);
      setResult(null);
      setPreviewFailed(null);
      mutate({ dryRun: true, disconnectConsumers: disconnect }, { onSuccess: setPreview, onError: setPreviewFailed });
    },
    [mutate],
  );

  // The preview runs when the dialog opens, not on a second click: the operator
  // asked to delete, and the estimate is what they need in order to decide.
  useEffect(() => {
    if (opened) takePreview(false);
  }, [opened, takePreview]);

  const close = () => {
    setPreview(null);
    setResult(null);
    setPreviewFailed(null);
    setDisconnectConsumers(false);
    remove.reset();
    onClose();
  };

  // The subscription view behind this dialog is dismissed only when the subscription is really gone, which is a
  // positive check on every node: a run that failed everywhere, or reached no live node at all, is
  // not partial either.
  const dismiss = () => {
    const gone = result !== null && appliedEverywhere(result);
    close();
    if (gone) onDeleted();
  };

  const overCap = preview?.overCap ?? false;

  return (
    <ConfirmDialog
      opened={opened}
      onClose={dismiss}
      title={result ? `Result of deleting ${subscription.name}` : `Delete ${subscription.name}`}
      tone="danger"
      confirmLabel={overCap ? 'Delete anyway, over the cap' : 'Delete this subscription'}
      // Also locked while the preview is being taken, so the hold cannot arm a delete that
      // has not been shown its blast radius.
      pending={remove.isPending}
      onConfirm={() =>
        remove.mutate({ dryRun: false, override: overCap, disconnectConsumers }, { onSuccess: setResult })
      }
      result={result ? <NodeOutcomeSummary outcome={result} destructive /> : undefined}
      consequence={
        result ? null : (
          <DeleteConsequence
            consumers={subscription.totalConsumerCount}
            forwardRoutes={forwardRoutes}
            disconnectConsumers={disconnectConsumers}
            pending={remove.isPending}
            preview={preview}
            previewFailed={previewFailed}
            deleteError={remove.isError ? remove.error : null}
            onDisconnectChange={(next) => {
              setDisconnectConsumers(next);
              takePreview(next);
            }}
          />
        )
      }
    />
  );
}

/** What deleting a subscription destroys, as the confirmation states it: the preview, the cap and the consumer choice. */
function DeleteConsequence({
  consumers,
  forwardRoutes,
  disconnectConsumers,
  pending,
  preview,
  previewFailed,
  deleteError,
  onDisconnectChange,
}: Readonly<{
  consumers: number;
  forwardRoutes: boolean;
  disconnectConsumers: boolean;
  pending: boolean;
  preview: LifecycleOutcomeView | null;
  previewFailed: Error | null;
  deleteError: Error | null;
  onDisconnectChange: (disconnect: boolean) => void;
}>) {
  return (
    <Stack gap="md">
      <Text size="sm">
        This destroys the subscription and every message it holds, on every live node. It cannot be undone. A
        subscription created again starts empty.
      </Text>
      {/* Only Artemis forwards a route into a subscription's destination; a RabbitMQ queue is fed by bindings. */}
      {forwardRoutes ? (
        <Text size="sm">
          If the delete leaves nothing bound to this subscription&apos;s destination, forward routes into it are removed
          too. Each node below names the routes it removes and keeps.
        </Text>
      ) : null}

      <Checkbox
        label="Disconnect this subscription's consumers"
        description={`${formatNumber(consumers)} ${
          consumers === 1 ? 'consumer was' : 'consumers were'
        } attached at the last update. Without this, a node with consumers refuses the delete. If auto-create is on, a client that reconnects can create the subscription again.`}
        checked={disconnectConsumers}
        // Locked while any call is in flight: a new preview on the same mutation would drop
        // the real delete's result, and the operator would never see what it did.
        disabled={pending}
        onChange={(e) => onDisconnectChange(e.currentTarget.checked)}
      />

      <div aria-live="polite">
        {pending && !preview ? (
          <Text size="sm" c="dimmed">
            Counting what would be destroyed…
          </Text>
        ) : null}

        {/* An unavailable estimate is stated, never omitted — an absent number
            reads as zero, which is exactly the wrong thing to infer here. */}
        {previewFailed ? (
          <ErrorState
            variant="inline"
            error={previewFailed}
            next="How many messages this would destroy is unknown: the estimate could not be taken. The delete can still proceed."
          />
        ) : null}

        {preview ? <NodeOutcomeSummary outcome={preview} destructive /> : null}
      </div>

      <IdentityBasisNote basis={preview?.identityBasis} />

      {preview?.overCap ? (
        <Notice tone="warning" title="Over the safety cap">
          This would destroy {formatNumber(preview.totalAffected)} messages, over the cap of {formatNumber(preview.cap)}
          . Confirming overrides the cap, and the audit log records it.
        </Notice>
      ) : null}

      {deleteError && !previewFailed ? <ErrorState error={deleteError} variant="inline" /> : null}
    </Stack>
  );
}
