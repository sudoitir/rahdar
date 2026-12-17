import { useEffect } from 'react';
import { Stack, Text } from '@mantine/core';

import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { StaleNotice } from './StaleNotice.tsx';
import { heldOf } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import {
  opTitle,
  useApplyConnector,
  usePreviewConnector,
  type ConnectorOp,
  type ConnectorPreview,
  type SettingChange,
} from './connectApi.ts';

const APPLY: ActionVerb = { verb: 'Apply', past: 'Applied', progressive: 'Applying' };

const MASKED_WORDS: Record<SettingChange['change'], string> = {
  added: 'set',
  changed: 'changed',
  removed: 'removed',
  unchanged: 'unchanged',
};

/** A value for the review: a secret reads set, changed or unchanged and is never a value. */
function shown(c: SettingChange, side: 'before' | 'after'): string {
  if (c.masked) {
    // A secret's value never travels: the kind of change is all there is to say.
    if (side === 'before') return c.change === 'added' ? 'Not set' : 'Hidden (set)';
    return c.change === 'removed' ? 'Removed' : `Hidden (${MASKED_WORDS[c.change]})`;
  }
  const value = side === 'before' ? c.before : c.after;
  if (value === null || value === undefined) return side === 'after' && c.change === 'removed' ? 'Removed' : 'Not set';
  return value;
}

const CHANGE_COLUMNS: Column<SettingChange>[] = [
  { id: 'key', header: 'Setting', accessor: (c) => c.key, kind: 'identifier', priority: 'essential' },
  { id: 'before', header: 'Before', accessor: (c) => shown(c, 'before'), kind: 'code', priority: 'essential' },
  { id: 'after', header: 'After', accessor: (c) => shown(c, 'after'), kind: 'code', priority: 'essential' },
  {
    id: 'change',
    header: 'Change',
    accessor: (c) => MASKED_WORDS[c.change],
    kind: 'status',
    priority: 'high',
  },
];

const ERROR_COLUMNS: Column<ConnectorPreview['errors'][number]>[] = [
  { id: 'key', header: 'Setting', accessor: (e) => e.key, kind: 'identifier', priority: 'essential' },
  {
    id: 'message',
    header: 'Problem',
    accessor: (e) => e.message,
    cell: (e) => <StatusBadge tone="danger">{e.message}</StatusBadge>,
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
];

function blockedReason(stale: boolean, preview: ConnectorPreview | undefined, checking: boolean): string | undefined {
  if (stale) return 'Review again to apply: the connector changed.';
  if (checking) return 'Reading what this would do.';
  if (preview && (!preview.valid || preview.errors.length > 0)) {
    return 'The Connect cluster rejects at least one setting. Close this, fix it, then review again.';
  }
  return undefined;
}

/**
 * The review and the hold for one change to a connector: it asks the server what the change would do (the settings
 * before and after, the tasks and topics it touches, the plugin's own validation), says so in words, and applies it
 * only after a press and hold, against the connector as the review read it. Secrets read set, changed or unchanged.
 */
export function ConnectReview({
  clusterId,
  op,
  onClose,
  onApplied,
  onHeld,
}: Readonly<{
  clusterId: string;
  /** What is asked; null while no review is open. */
  op: ConnectorOp | null;
  onClose: () => void;
  /** Called once the change ran, after the dialog's own notice. */
  onApplied?: (op: ConnectorOp) => void;
  /** Called with the request's id when the change was held for approval instead of run. */
  onHeld?: (id: string, op: ConnectorOp) => void;
}>) {
  const preview = usePreviewConnector(clusterId);
  const apply = useApplyConnector(clusterId);
  const { mutate: review, reset: resetPreview } = preview;
  const { reset: resetApply } = apply;

  useEffect(() => {
    if (op) review(op);
    else {
      resetPreview();
      resetApply();
    }
  }, [op, review, resetPreview, resetApply]);

  const reviewed = preview.data;
  const close = () => {
    resetPreview();
    resetApply();
    onClose();
  };
  const run = () => {
    if (!op || !reviewed) return;
    apply.mutate(
      { op, etag: reviewed.etag },
      {
        onSuccess: () => {
          notify.succeeded({ action: APPLY, subject: opTitle(op).toLowerCase() });
          close();
          onApplied?.(op);
        },
        onError: (error) => {
          if (error.status === 412) return;
          const heldRequest = heldOf(error);
          if (heldRequest) onHeld?.(heldRequest.id, op);
          notify.settle(error, {
            action: APPLY,
            subject: opTitle(op).toLowerCase(),
            cause: error.message,
            next: 'Check the audit log for what ran, then try again.',
            onHeld: close,
          });
        },
      },
    );
  };

  return (
    <ConfirmDialog
      scroll="dialog"
      opened={op !== null}
      onClose={close}
      title={op ? opTitle(op) : ''}
      size="lg"
      hold
      tone={reviewed?.destructive || (op?.kind === 'control' && op.action === 'pause') ? 'danger' : 'default'}
      confirmLabel={op ? opTitle(op) : 'Apply'}
      blocked={
        preview.isError
          ? 'The review failed, so nothing can be applied. Close this and try again.'
          : blockedReason(apply.error?.status === 412, reviewed, preview.isPending)
      }
      pending={apply.isPending}
      onConfirm={run}
      consequence={
        <Stack gap="sm">
          {apply.error?.status === 412 && op ? (
            <StaleNotice
              what="The connector"
              onReviewAgain={() => {
                resetApply();
                review(op);
              }}
            />
          ) : null}
          {preview.isPending ? <Text size="sm">Reading what this would do…</Text> : null}
          {preview.isError ? <ErrorState variant="inline" error={preview.error} /> : null}
          {op?.kind === 'control' && op.action === 'pause' ? (
            <Text size="sm">
              While it is paused nothing is read or written for{' '}
              {reviewed && reviewed.topics.length > 0 ? reviewed.topics.join(', ') : 'its topics'}: the lag of a sink
              grows until you resume it.
            </Text>
          ) : null}
          {reviewed?.words.map((line) => (
            <Text key={line} size="sm">
              {line}
            </Text>
          ))}
          {reviewed && reviewed.topics.length > 0 ? (
            <Text size="sm">Topics it touches: {reviewed.topics.join(', ')}.</Text>
          ) : null}
          {reviewed && reviewed.errors.length > 0 ? (
            <Notice tone="warning" title="The Connect cluster rejects these settings">
              <DataTable
                variant="static"
                columnsMenu={false}
                label="Rejected settings"
                storageKey="kafka.connect.review.errors"
                columns={ERROR_COLUMNS}
                data={reviewed.errors}
                rowKey={(e) => e.key}
                height={{ maxRows: 6 }}
                empty={null}
              />
            </Notice>
          ) : null}
          {reviewed && reviewed.changes.length > 0 ? (
            <DataTable
              variant="static"
              columnsMenu={false}
              label="Settings to change"
              storageKey="kafka.connect.review"
              columns={CHANGE_COLUMNS}
              data={reviewed.changes}
              rowKey={(c) => c.key}
              height={{ maxRows: 10 }}
              empty={null}
            />
          ) : null}
        </Stack>
      }
    />
  );
}
