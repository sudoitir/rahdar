import { useMemo } from 'react';
import { Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { absoluteLabel, elapsedLabel, useServerNow } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { formatNumber } from '../../ui/number.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, MiddleTruncate, type Column } from '../../ui/table/index.ts';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { useOutlook, type OutlookItem, type OutlookView } from './api.ts';

const STATE = {
  LOST: { word: 'Deleted unread', tone: 'danger' },
  EXPIRING: { word: 'May expire unread', tone: 'warning' },
  STORAGE: { word: 'Storage fills up', tone: 'warning' },
  DATABASE: { word: 'History runs out of room', tone: 'warning' },
} as const;

/** A line of the page: what a cluster loses or runs out of, or the database of Rahdar itself, which is on none. */
type Row = Omit<OutlookItem, 'kind' | 'cluster'> & { kind: keyof typeof STATE; cluster?: OutlookItem['cluster'] };

/** A full disk is no forecast any more. */
const stateOf = (i: Row) =>
  i.kind === 'STORAGE' && !i.by ? ({ word: 'Storage full', tone: 'danger' } as const) : STATE[i.kind];

/** When it happens or since when it does; a day for storage, as its date is no more exact than that. */
function when(i: Row, now: number): string {
  if (i.since) return `Since ${elapsedLabel(now - Date.parse(i.since))} ago`;
  if (!i.by) return 'Now';
  const left = Date.parse(i.by) - now;
  if (i.kind === 'STORAGE' || i.kind === 'DATABASE') {
    const days = Math.max(0, Math.round(left / 86_400_000));
    return days < 1 ? 'Within a day' : `In about ${formatNumber(days)} day${days === 1 ? '' : 's'}`;
  }
  return left <= 0 ? 'Any time now' : `Any time within ${elapsedLabel(left)}`;
}

function howMuch(i: Row): string {
  if (i.kind === 'LOST' || i.kind === 'EXPIRING') return `≈ ${formatNumber(i.messages ?? 0)} messages`;
  return i.usedPercent == null ? 'Free space shrinks' : `${formatNumber(i.usedPercent)}% of its limit`;
}

function subject(i: Row) {
  const name = <MiddleTruncate text={i.subject} />;
  if (i.kind === 'DATABASE') {
    return (
      <Link to="/admin" search={{ tab: 'data' } as never} className={linkClasses.link}>
        {i.subject}
      </Link>
    );
  }
  if (!i.cluster || !i.subjectId) return name;
  return (
    <Link
      to={`/clusters/${i.cluster.id}/subscriptions`}
      search={{ subscription: i.subjectId }}
      className={linkClasses.link}
    >
      {name}
    </Link>
  );
}

const columns = (now: number): Column<Row>[] => [
  {
    id: 'state',
    header: 'What',
    accessor: (i) => stateOf(i).word,
    cell: (i) => <StatusBadge tone={stateOf(i).tone}>{stateOf(i).word}</StatusBadge>,
    kind: 'text',
    priority: 'essential',
  },
  {
    id: 'subject',
    header: 'Where',
    accessor: (i) => i.subject,
    cell: subject,
    kind: 'identifier',
    priority: 'essential',
  },
  {
    id: 'when',
    header: 'When',
    accessor: (i) => when(i, now),
    cell: (i) => <span title={absoluteLabel(i.since ?? i.by)}>{when(i, now)}</span>,
    kind: 'text',
    priority: 'essential',
  },
  { id: 'much', header: 'How much', accessor: howMuch, kind: 'text', priority: 'high' },
  {
    id: 'destination',
    header: 'Topic',
    accessor: (i) => i.destination ?? '',
    kind: 'identifier',
    priority: 'low',
  },
  {
    id: 'cluster',
    header: 'Cluster',
    accessor: (i) => i.cluster?.name ?? '',
    cell: (i) =>
      i.cluster && (
        <Link to={`/clusters/${i.cluster.id}`} className={linkClasses.link}>
          {i.cluster.name}
        </Link>
      ),
    kind: 'identifier',
    priority: 'high',
  },
];

const count = (n: number, one: string, more: string) => `${formatNumber(n)} ${n === 1 ? one : more}`;

/** What could not be told, so that a short list is not taken for a clean one. */
function unknowns(v: OutlookView): string[] {
  return [
    v.clustersNotChecked > 0 && `${count(v.clustersNotChecked, 'cluster', 'clusters')} not checked yet`,
    v.notChecked > 0 && `${count(v.notChecked, 'group', 'groups')} not checked`,
    v.storageNotKnown > 0 && `storage of ${count(v.storageNotKnown, 'node', 'nodes')} not known yet`,
    v.storageNotReported > 0 && `${count(v.storageNotReported, 'cluster', 'clusters')} without storage figures`,
    v.readersNotSeen && 'Kafka Streams groups not checked',
  ].filter((words) => words !== false);
}

function rowsOf(v: OutlookView): Row[] {
  return v.database ? [...v.items, { kind: 'DATABASE', subject: 'Rahdar database', ...v.database }] : v.items;
}

/** Two rows are of one group when it reads two topics whose names are withheld. */
function keyed(items: Row[]): (Row & { key: string })[] {
  const seen = new Map<string, number>();
  return items.map((i) => {
    const key = `${i.kind}:${i.cluster?.id ?? ''}:${i.subjectId ?? i.subject}`;
    const nth = seen.get(key) ?? 0;
    seen.set(key, nth + 1);
    return { ...i, key: `${key}:${nth}` };
  });
}

/** What the estate loses or runs out of, the most urgent first. */
export function OutlookPage() {
  useDisplayZone();
  const now = useServerNow(60_000);
  const outlook = useOutlook();
  const v = outlook.data;
  const cols = useMemo(() => columns(now), [now]);
  const rows = useMemo(() => keyed(v ? rowsOf(v) : []), [v]);
  const open = v ? unknowns(v).join(' · ') : '';
  return (
    <Page fill>
      <PageHeader title="Outlook" description="What is lost or runs out unless somebody acts." />
      {v && rows.length > 0 && open && (
        <Toolbar
          label="What is not known"
          start={
            <Text size="xs" c="dimmed">
              {open.charAt(0).toUpperCase() + open.slice(1)}
            </Text>
          }
        />
      )}
      <DataTable
        label="Outlook"
        storageKey="estate.outlook"
        height="fill"
        columns={cols}
        data={rows}
        rowKey={(i) => i.key}
        loading={outlook.isPending}
        error={
          outlook.isError ? <ErrorState error={outlook.error} onRetry={() => void outlook.refetch()} /> : undefined
        }
        empty={
          v ? (
            <EmptyState
              kind="empty"
              title={open ? 'Nothing found so far' : 'Nothing runs out'}
              description={open ? `Still open: ${open}.` : 'No group misses messages and no storage fills up.'}
            />
          ) : undefined
        }
      />
    </Page>
  );
}
