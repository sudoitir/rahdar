import { useState } from 'react';
import { Button, Input, MultiSelect, Select, Stack, Text, TextInput } from '@mantine/core';
import { DateTimePicker } from '@mantine/dates';

import { ApiError, operationOf } from '../../kernel/api/request.ts';
import { displayZone, instantOfWallClock, useDisplayZone } from '../../kernel/time/timezone.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { OutcomeSummary } from '../../ui/NodeOutcomeSummary.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { DataTable, type Column } from '../../ui/table/index.ts';
import {
  usePreviewOffsetReset,
  useResetOffsets,
  type GroupDetail,
  type ResetOutcome,
  type ResetPartition,
  type ResetPreview,
  type ResetRequest,
  type ResetTarget,
} from './api.ts';

const RESET: ActionVerb = { verb: 'Reset', past: 'Reset', progressive: 'Resetting' };

const TARGETS: { value: ResetTarget; label: string }[] = [
  { value: 'earliest', label: 'The earliest offset' },
  { value: 'latest', label: 'The latest offset' },
  { value: 'time', label: 'A time' },
  { value: 'offset', label: 'An offset' },
];

const plural = (n: number, noun: string) => `${n.toLocaleString()} ${noun}${n === 1 ? '' : 's'}`;

/** What is wrong with the value the target needs, or null. */
function valueProblem(to: ResetTarget, value: string): string | null {
  if (to === 'offset') return /^\d+$/.test(value.trim()) ? null : 'Enter the offset as a whole number, such as 120.';
  if (to === 'time') {
    return instantOfWallClock(value) ? null : 'Choose the time to move to.';
  }
  return null;
}

/** What the API takes for the target: the offset, or the instant the picked wall-clock time names. */
function targetValue(to: ResetTarget, value: string): string | undefined {
  if (to === 'offset') return value.trim();
  if (to === 'time') return instantOfWallClock(value)?.toISOString();
  return undefined;
}

const COLUMNS: Column<ResetPartition>[] = [
  { id: 'topic', header: 'Topic', accessor: (p) => p.topic, kind: 'identifier', priority: 'essential' },
  { id: 'partition', header: 'Partition', accessor: (p) => p.partition, kind: 'number', priority: 'essential' },
  {
    id: 'current',
    header: 'Now at',
    accessor: (p) => (p.current == null ? 'None' : p.current.toLocaleString()),
    kind: 'number',
    priority: 'high',
  },
  {
    id: 'next',
    header: 'Moves to',
    accessor: (p) => (p.next == null ? 'Refused' : p.next.toLocaleString()),
    kind: 'number',
    priority: 'essential',
  },
  {
    id: 'skipped',
    header: 'Records skipped',
    short: 'Skipped',
    description: 'Records the group would never read, moving forward',
    accessor: (p) => p.skipped.toLocaleString(),
    kind: 'number',
    priority: 'high',
  },
  {
    id: 'reread',
    header: 'Records read again',
    short: 'Re-read',
    description: 'Records the group would read a second time, moving back',
    accessor: (p) => p.reread.toLocaleString(),
    kind: 'number',
    priority: 'high',
  },
  { id: 'note', header: 'Note', accessor: (p) => p.refused ?? p.note ?? '', kind: 'text', priority: 'low', wrap: true },
];

function Totals({ preview }: Readonly<{ preview: ResetPreview }>) {
  const movable = preview.partitions.filter((p) => !p.refused);
  const skipped = movable.reduce((n, p) => n + p.skipped, 0);
  const reread = movable.reduce((n, p) => n + p.reread, 0);
  return (
    <Text size="sm" fw="strong">
      {`Moves ${plural(movable.length, 'partition')}: skips ${plural(skipped, 'record')} and reads ${plural(reread, 'record')} again.`}
    </Text>
  );
}

/** Why the reset is not offered yet, or undefined when the preview may be confirmed. */
function resetBlocked(
  partial: ResetOutcome | null,
  stale: boolean,
  error: ApiError | null,
  current: ResetPreview | null,
): string | undefined {
  if (partial) return 'The reset stopped part way. Close this and preview the topics that did not move.';
  if (stale) return 'The group changed since the preview. Preview it again.';
  if (error?.status === 409) return error.message;
  if (!current) return 'Preview the reset first: the button waits for what it would move.';
  if (current.blocked) return current.blocked;
  const refused = current.partitions.filter((partition) => partition.refused);
  if (refused.length === 0) return undefined;
  return `${plural(refused.length, 'partition')} cannot be moved to that position, as the table says. Choose another position or other topics.`;
}

/** The offset or time the target needs, or the problem with a target that needs neither. */
function resetValue(to: ResetTarget | null, value: string, problem: string | null, onValue: (value: string) => void) {
  if (to === 'offset') {
    return (
      <TextInput
        label="Offset"
        value={value}
        error={problem}
        onChange={(event) => onValue(event.currentTarget.value)}
      />
    );
  }
  if (to === 'time') {
    return (
      <DateTimePicker
        label={`Time (${displayZone()})`}
        placeholder="DD MMM YYYY HH:mm:ss"
        valueFormat="DD MMM YYYY HH:mm:ss"
        withSeconds
        value={value || null}
        error={problem}
        onChange={(next) => onValue(next ?? '')}
      />
    );
  }
  if (!to || !problem) return null;
  return <Input.Error role="alert">{problem}</Input.Error>;
}

/** What the preview would move, or nothing once a reset has stopped part way. */
function resetEffect(current: ResetPreview | null, partial: ResetOutcome | null) {
  if (!current || partial) return null;
  const named = current.members.length > 0 && !current.members.every((member) => current.blocked?.includes(member));
  return (
    <Stack gap="xs" aria-live="polite">
      {current.blocked ? (
        <Notice tone="warning" title="This group cannot be reset right now">
          <Stack gap="xs">
            <Text size="sm">{current.blocked}</Text>
            {named ? <Text size="sm">{`Members: ${current.members.join(', ')}.`}</Text> : null}
          </Stack>
        </Notice>
      ) : null}
      {/* A reset that cannot run moves nothing: the reason is the whole answer, not a table of moves. */}
      {current.blocked ? null : (
        <>
          <Totals preview={current} />
          <DataTable
            variant="static"
            label="Partitions the reset would move"
            storageKey="kafka.reset"
            columns={COLUMNS}
            data={current.partitions}
            rowKey={(partition) => `${partition.topic}/${partition.partition}`}
            height={{ maxRows: 10 }}
            empty={null}
          />
        </>
      )}
    </Stack>
  );
}

/**
 * Reset a group's committed offsets (ADR-0216): choose the topics and where to move, preview what each
 * partition would skip or read again and who still holds the group, then confirm by pressing and holding.
 * The preview's etag is what the reset runs against: a group that changed since is refused as stale, and
 * the operator previews again. A group with members or in a rebalance cannot be reset, and says which.
 */
export function OffsetResetDialog({
  clusterId,
  group,
  opened,
  onClose,
}: Readonly<{ clusterId: string; group: GroupDetail; opened: boolean; onClose: () => void }>) {
  const topics = group.topics.filter((t) => !t.deleted).map((t) => t.topic);
  useDisplayZone();
  const preview = usePreviewOffsetReset(clusterId, group.id);
  const reset = useResetOffsets(clusterId, group.id);
  const [chosen, setChosen] = useState<string[]>(topics);
  // No target is chosen for the operator: each one skips or repeats work.
  const [to, setTo] = useState<ResetTarget | null>(null);
  const [value, setValue] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const [shown, setShown] = useState<{ key: string; data: ResetPreview } | null>(null);
  const [stale, setStale] = useState(false);
  const [partial, setPartial] = useState<ResetOutcome | null>(null);

  const request = (target: ResetTarget): ResetRequest => ({
    topics: chosen.length === topics.length ? undefined : chosen,
    to: target,
    value: targetValue(target, value),
  });
  const key = to && JSON.stringify(request(to));
  const current = shown && shown.key === key ? shown.data : null;

  const forget = () => {
    setShown(null);
    setStale(false);
    setPartial(null);
    setProblem(null);
    preview.reset();
    reset.reset();
  };
  const runPreview = () => {
    forget();
    if (!to) return setProblem('Choose where to move the offsets.');
    const issue = valueProblem(to, value);
    if (issue) return setProblem(issue);
    if (chosen.length === 0) return setProblem('Choose at least one topic.');
    const asked = request(to);
    preview.mutate(asked, { onSuccess: (data) => setShown({ key: JSON.stringify(asked), data }) });
  };
  const dismiss = () => {
    forget();
    onClose();
  };
  const run = () => {
    if (!current || !to) return;
    reset.mutate(
      { ...request(to), etag: current.etag },
      {
        onSuccess: (outcome) => {
          if (outcome.failure) {
            // Part way: the topics that moved stay moved, so the dialog stays to say which did not, and why.
            notify.partial({
              action: RESET,
              subject: `the offsets of ${group.id}`,
              reached: `${outcome.movedTopics.length} of ${outcome.movedTopics.length + outcome.notMovedTopics.length} topics`,
              next: outcome.failure,
            });
            setPartial(outcome);
            return;
          }
          notify.succeeded({
            action: RESET,
            subject: `the offsets of ${group.id}`,
            operation: operationOf(outcome),
          });
          dismiss();
        },
        onError: (error) => {
          if (error.status === 412) {
            setStale(true);
            setShown(null);
            return;
          }
          if (error.status === 409 || error.status === 400) return;
          notify.settle(error, {
            action: RESET,
            subject: `the offsets of ${group.id}`,
            cause: error.message,
            next: 'Check the audit log for what ran, then try again.',
            onHeld: dismiss,
          });
        },
      },
    );
  };

  const blocked = resetBlocked(partial, stale, reset.error, current);
  const refused = reset.error && (reset.error.status === 409 || reset.error.status === 400) ? reset.error : null;

  return (
    <ConfirmDialog
      opened={opened}
      onClose={dismiss}
      title={`Reset the offsets of ${group.id}`}
      tone="danger"
      size="lg"
      align="top"
      confirmLabel={
        current ? `Reset ${plural(current.partitions.filter((p) => !p.refused).length, 'partition')}` : 'Reset offsets'
      }
      blocked={blocked}
      pending={reset.isPending}
      onConfirm={run}
      consequence={
        <Stack gap="sm">
          <Text size="sm">
            Moves where {group.id} will read next. Records it skips are not read by this group; records it reads again
            are processed twice. Only an empty group can be reset.
          </Text>
          <MultiSelect
            label="Topics"
            data={topics}
            value={chosen}
            onChange={(v) => {
              setChosen(v);
              forget();
            }}
            clearable={false}
          />
          <Select
            label="Move to"
            data={TARGETS}
            placeholder="Choose a position"
            allowDeselect={false}
            error={to ? null : problem}
            value={to}
            onChange={(v) => {
              setTo(v as ResetTarget | null);
              setValue('');
              forget();
            }}
          />
          {resetValue(to, value, problem, (next) => {
            setValue(next);
            forget();
          })}
          <div>
            <Button size="xs" variant="default" loading={preview.isPending} onClick={runPreview}>
              Preview the reset
            </Button>
          </div>
          {preview.isError ? <ErrorState variant="inline" error={preview.error} /> : null}
          {stale ? (
            <Notice tone="warning" title="The group changed since the preview">
              Its members or offsets are not what the preview showed. Preview the reset again before confirming.
            </Notice>
          ) : null}
          {refused ? <RefusalNotice error={refused} /> : null}
          {partial ? <PartialReset outcome={partial} /> : null}
          {resetEffect(current, partial)}
        </Stack>
      }
    />
  );
}

/** A reset the system refused: the reason, and for an offset out of range, which partitions. */
function RefusalNotice({ error }: Readonly<{ error: ApiError }>) {
  return (
    <Notice
      tone="warning"
      title={error.status === 409 ? 'The system refuses the reset' : 'The offsets are out of range'}
    >
      <Stack gap="xs">
        <Text size="sm">{error.message}</Text>
        {error.fieldErrors.map((f) => (
          <Text key={`${f.field}${f.message}`} size="sm">{`${f.field}: ${f.message}`}</Text>
        ))}
      </Stack>
    </Notice>
  );
}

/** A reset that stopped part way: which topics moved and how far, which stayed where they were, and why it stopped. */
function PartialReset({ outcome }: Readonly<{ outcome: ResetOutcome }>) {
  const movedIn = (topic: string) => outcome.partitions.filter((p) => p.topic === topic && p.next != null).length;
  return (
    <OutcomeSummary
      verdict={`Partly reset: ${outcome.failure}`}
      verdictTone="danger"
      total={`${outcome.movedTopics.length} of ${outcome.movedTopics.length + outcome.notMovedTopics.length} topics moved`}
      rows={[
        ...outcome.movedTopics.map((topic) => ({
          key: topic,
          name: topic,
          count: plural(movedIn(topic), 'partition'),
          status: 'Moved',
        })),
        ...outcome.notMovedTopics.map((topic) => ({
          key: topic,
          name: topic,
          status: 'Not moved',
          tone: 'danger' as const,
          detail: outcome.failure,
        })),
      ]}
    />
  );
}
