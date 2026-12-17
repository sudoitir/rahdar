import { useEffect } from 'react';
import { Stack, Text } from '@mantine/core';

import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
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

/** The verb of what was asked, so a toast says "Restarted orders-sink", not "Applied". */
function verbOf(op: ConnectorOp): ActionVerb {
  if (op.kind === 'create') return { verb: 'Create', past: 'Created', progressive: 'Creating' };
  if (op.kind === 'config') return { verb: 'Change', past: 'Changed', progressive: 'Changing' };
  if (op.action === 'delete') return { verb: 'Delete', past: 'Deleted', progressive: 'Deleting' };
  if (op.action === 'restart') return { verb: 'Restart', past: 'Restarted', progressive: 'Restarting' };
  if (op.action === 'pause') return { verb: 'Pause', past: 'Paused', progressive: 'Pausing' };
  return { verb: 'Resume', past: 'Resumed', progressive: 'Resuming' };
}

const subjectOf = (op: ConnectorOp): string => (op.kind === 'create' ? `connector ${op.name}` : op.name);

const MASKED_WORDS: Record<SettingChange['change'], string> = {
  added: 'set',
  changed: 'changed',
  removed: 'removed',
  unchanged: 'unchanged',
};

const CHANGE_WORDS: Record<SettingChange['change'], string> = {
  added: 'Set',
  changed: 'Changed',
  removed: 'Removed',
  unchanged: 'Unchanged',
};

/** A value for the review: a secret reads set, changed or unchanged and is never a value. */
function shown(c: SettingChange, side: 'before' | 'after'): string {
  if (c.masked) {
    // A secret's value never travels: the kind of change is all there is to say.
    if (side === 'before') return c.change === 'added' ? 'Not set' : 'Hidden (set)';
    return c.change === 'removed' ? '—' : `Hidden (${MASKED_WORDS[c.change]})`;
  }
  const value = side === 'before' ? c.before : c.after;
  if (value === null || value === undefined) return side === 'after' && c.change === 'removed' ? '—' : 'Not set';
  return value;
}

const CHANGE_COLUMNS: Column<SettingChange>[] = [
  // The key is sized to its content and the values wrap, so a long class name or URL is read whole.
  { id: 'key', header: 'Setting', accessor: (c) => c.key, kind: 'status', priority: 'essential', wrap: true },
  {
    id: 'before',
    header: 'Before',
    accessor: (c) => shown(c, 'before'),
    kind: 'text',
    priority: 'essential',
    wrap: true,
  },
  { id: 'after', header: 'After', accessor: (c) => shown(c, 'after'), kind: 'text', priority: 'essential', wrap: true },
  {
    id: 'change',
    header: 'Change',
    accessor: (c) => CHANGE_WORDS[c.change],
    kind: 'status',
    priority: 'essential',
  },
];

const ERROR_COLUMNS: Column<ConnectorPreview['errors'][number]>[] = [
  { id: 'key', header: 'Setting', accessor: (e) => e.key, kind: 'status', priority: 'essential', wrap: true },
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
  if (stale) return 'The connector changed after you reviewed this, so nothing was applied.';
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
        onSuccess: (outcome) => {
          if (outcome.outcome === 'partial') {
            // The call went through but the connector does not read as the action leaves it: said, with what is wrong.
            notify.partial({
              action: verbOf(op),
              subject: subjectOf(op),
              reached: 'part of it',
              next: outcome.notes.join(' '),
            });
          } else notify.succeeded({ action: verbOf(op), subject: subjectOf(op) });
          close();
          onApplied?.(op);
        },
        onError: (error) => {
          if (error.status === 412) return;
          const heldRequest = heldOf(error);
          if (heldRequest) onHeld?.(heldRequest.id, op);
          notify.settle(error, {
            action: verbOf(op),
            subject: subjectOf(op),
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
      reviewAgain={
        apply.error?.status === 412 && op
          ? () => {
              resetApply();
              review(op);
            }
          : undefined
      }
      pending={apply.isPending}
      onConfirm={run}
      consequence={
        <Stack gap="sm">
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
                stickyHeader={false}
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
              stickyHeader={false}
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
