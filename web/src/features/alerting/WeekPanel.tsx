import { useMemo } from 'react';
import { Text } from '@mantine/core';

import { elapsedLabel } from '../../kernel/time/time.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { formatNumber } from '../../ui/number.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, MiddleTruncate, type Column } from '../../ui/table/index.ts';
import { useAlertWeek, type AlertWeekRow } from './api.ts';
import { FiringPlace, NameWithMark } from './cells.tsx';
import { subjectWords } from './words.ts';

const CHANGE = {
  NEW: { word: 'New', tone: 'warning' },
  WORSE: { word: 'Worse', tone: 'danger' },
  SAME: { word: 'About the same', tone: 'neutral' },
  NOT_KNOWN: { word: 'Not compared', tone: 'neutral' },
  BETTER: { word: 'Better', tone: 'neutral' },
  GONE: { word: 'Gone', tone: 'neutral' },
} as const;

/** An alert that began before the week and still fires did not fire again in it. */
const fired = (n: number) => (n === 0 ? '0' : `${formatNumber(n)}×`);
const lasted = (seconds: number) => (seconds === 0 ? '—' : elapsedLabel(seconds * 1_000));
function amount(firings?: number | null, seconds?: number | null): string {
  if (firings == null || seconds == null) return '—';
  return firings === 0 && seconds === 0 ? 'None' : `${fired(firings)}, ${lasted(seconds)}`;
}

const rowKey = (r: AlertWeekRow) => `${r.clusterId ?? ''}:${r.ruleId}:${r.subjectKey}`;

const columns = (names: ReadonlyMap<string, string>): Column<AlertWeekRow>[] => [
  {
    id: 'change',
    header: 'Change',
    accessor: (r) => CHANGE[r.change].word,
    cell: (r) => <StatusBadge tone={CHANGE[r.change].tone}>{CHANGE[r.change].word}</StatusBadge>,
    kind: 'text',
    priority: 'essential',
  },
  {
    id: 'rule',
    header: 'Rule',
    accessor: (r) => r.ruleName,
    cell: (r) => <NameWithMark name={r.ruleName} clusterId={r.clusterId} alert={r.openSeq ?? undefined} />,
    kind: 'identifier',
    priority: 'essential',
  },
  {
    id: 'subject',
    header: 'Subject',
    accessor: (r) => subjectWords(r.subjectKey),
    cell: (r) => <MiddleTruncate text={subjectWords(r.subjectKey)} />,
    kind: 'identifier',
    priority: 'essential',
  },
  {
    id: 'now',
    header: 'This week',
    accessor: (r) => amount(r.firings, r.seconds),
    description: 'How often it fired in the last 7 days, and for how long in all',
    kind: 'text',
    priority: 'high',
  },
  {
    id: 'before',
    header: 'Week before',
    accessor: (r) => amount(r.firingsBefore, r.secondsBefore),
    kind: 'text',
    priority: 'high',
  },
  {
    id: 'open',
    header: 'State',
    accessor: (r) => (r.openSeq == null ? 'Resolved' : 'Still firing'),
    kind: 'text',
    priority: 'high',
  },
  {
    id: 'cluster',
    header: 'Cluster',
    accessor: (r) => (r.clusterId ? (names.get(r.clusterId) ?? r.clusterId) : 'Installation'),
    cell: (r) => <FiringPlace clusterId={r.clusterId} name={r.clusterId ? names.get(r.clusterId) : undefined} />,
    kind: 'text',
    priority: 'high',
  },
];

/** What got worse, what got better and what still fires: the last seven days beside the seven before. */
export function WeekPanel({ names }: Readonly<{ names: ReadonlyMap<string, string> }>) {
  const week = useAlertWeek();
  const v = week.data;
  const cols = useMemo(() => columns(names), [names]);
  const notes = [
    v && v.rows.length > 0 && !v.comparable && 'The alert history does not cover the week before yet.',
    v?.more && `Only ${formatNumber(v.rows.length)} are listed.`,
  ].filter(Boolean);
  return (
    <>
      {notes.length > 0 && (
        <Text size="xs" c="dimmed">
          {notes.join(' ')}
        </Text>
      )}
      <DataTable
        label="Alerts this week"
        storageKey="alerting.week"
        height="fill"
        columns={cols}
        data={v?.rows ?? []}
        rowKey={rowKey}
        loading={week.isPending}
        error={week.isError ? <ErrorState error={week.error} onRetry={() => void week.refetch()} /> : undefined}
        empty={<EmptyState kind="empty" title="No alerts in two weeks" description="No rule you may see fired." />}
      />
    </>
  );
}
