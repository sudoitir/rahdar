import { Stack, Text } from '@mantine/core';

import { Link } from '@tanstack/react-router';

import type { ApiError } from '../../kernel/api/request.ts';
import { operationPath } from '../../ui/held.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { Notice } from '../../ui/Notice.tsx';
import { OutcomeSummary } from '../../ui/NodeOutcomeSummary.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import type { ResetOutcome, ResetPartition, ResetPreview } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

export const plural = (n: number, noun: string) => `${formatNumber(n)} ${noun}${n === 1 ? '' : 's'}`;

const COLUMNS: Column<ResetPartition>[] = [
  { id: 'topic', header: 'Topic', accessor: (p) => p.topic, kind: 'identifier', priority: 'essential' },
  { id: 'partition', header: 'Partition', accessor: (p) => String(p.partition), kind: 'number', priority: 'essential' },
  {
    id: 'current',
    header: 'Now at',
    accessor: (p) => (p.current == null ? 'None' : formatNumber(p.current)),
    kind: 'number',
    priority: 'high',
  },
  {
    id: 'next',
    header: 'Moves to',
    accessor: (p) => (p.next == null ? 'Refused' : formatNumber(p.next)),
    kind: 'number',
    priority: 'essential',
  },
  {
    id: 'skipped',
    header: 'Records skipped',
    short: 'Skipped',
    description: 'Records the group would never read, moving forward',
    accessor: (p) => formatNumber(p.skipped),
    kind: 'number',
    priority: 'high',
  },
  {
    id: 'reread',
    header: 'Records read again',
    short: 'Re-read',
    description: 'Records the group would read a second time, moving back',
    accessor: (p) => formatNumber(p.reread),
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
    <Text size="sm" fw="strong" aria-live="polite">
      {`Moves ${plural(movable.length, 'partition')}: skips ${plural(skipped, 'record')} and reads ${plural(reread, 'record')} again.`}
    </Text>
  );
}

/** What the reset would move, or who stops it. A reset that cannot run moves nothing, so the reason is the whole answer. */
export function ResetPlan({ plan }: Readonly<{ plan: ResetPreview }>) {
  if (plan.blocked) {
    const named = plan.members.length > 0 && !plan.members.every((member) => plan.blocked?.includes(member));
    return (
      <Notice tone="warning" title="This group cannot be reset right now">
        <Stack gap="xs">
          <Text size="sm">{plan.blocked}</Text>
          {named ? <Text size="sm">{`Members: ${plan.members.join(', ')}.`}</Text> : null}
          <Text size="sm">This page checks again every 5 seconds.</Text>
        </Stack>
      </Notice>
    );
  }
  return (
    <Stack gap="xs">
      <Totals preview={plan} />
      <DataTable
        variant="static"
        label="Partitions the reset would move"
        storageKey="kafka.reset"
        columns={COLUMNS}
        data={plan.partitions}
        rowKey={(partition) => `${partition.topic}/${partition.partition}`}
        height={{ maxRows: 16 }}
        empty={null}
      />
    </Stack>
  );
}

/** A reset the system refused: the reason, and for an offset out of range, which partitions. */
export function RefusalNotice({ error }: Readonly<{ error: ApiError }>) {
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
export function PartialReset({ outcome, operation }: Readonly<{ outcome: ResetOutcome; operation?: string }>) {
  const movedIn = (topic: string) => outcome.partitions.filter((p) => p.topic === topic && p.next != null).length;
  return (
    <Stack gap="sm">
      <OutcomeSummary
        verdict={`Partly reset: ${outcome.failure}`}
        verdictTone="danger"
        total={`${outcome.movedTopics.length} of ${outcome.movedTopics.length + outcome.unconfirmedTopics.length + outcome.notMovedTopics.length} topics moved`}
        rows={[
          ...outcome.movedTopics.map((topic) => ({
            key: topic,
            name: topic,
            count: plural(movedIn(topic), 'partition'),
            status: 'Moved',
          })),
          ...outcome.unconfirmedTopics.map((topic) => ({
            key: topic,
            name: topic,
            status: 'Not confirmed',
            tone: 'warning' as const,
            detail: outcome.failure,
          })),
          ...outcome.notMovedTopics.map((topic) => ({
            key: topic,
            name: topic,
            status: 'Not moved',
            tone: 'danger' as const,
            detail: outcome.unconfirmedTopics.length > 0 ? null : outcome.failure,
          })),
        ]}
      />
      {operation ? (
        <Link to={operationPath(operation)} className={linkClasses.link}>
          Put back what moved, or see what ran
        </Link>
      ) : null}
    </Stack>
  );
}
