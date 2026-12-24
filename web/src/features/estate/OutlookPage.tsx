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
  LOST: { word: 'Lost unread', tone: 'danger' },
  EXPIRING: { word: 'Expiring unread', tone: 'warning' },
  STORAGE: { word: 'Storage fills up', tone: 'warning' },
} as const;

/** A full disk is no forecast any more. */
const stateOf = (i: OutlookItem) =>
  i.kind === 'STORAGE' && !i.by ? ({ word: 'Storage full', tone: 'danger' } as const) : STATE[i.kind];

/** When it happens or since when it does; a day for storage, as its date is no more exact than that. */
function when(i: OutlookItem, now: number): string {
  if (i.since) return `Since ${elapsedLabel(now - Date.parse(i.since))} ago`;
  if (!i.by) return 'Now';
  const left = Date.parse(i.by) - now;
  if (i.kind === 'STORAGE') {
    const days = Math.max(0, Math.round(left / 86_400_000));
    return days < 1 ? 'Within a day' : `In about ${formatNumber(days)} day${days === 1 ? '' : 's'}`;
  }
  return left <= 0 ? 'Now' : `Within ${elapsedLabel(left)}`;
}

function howMuch(i: OutlookItem): string {
  if (i.kind !== 'STORAGE') return `≈ ${formatNumber(i.messages ?? 0)} messages`;
  return i.usedPercent == null ? 'Free space shrinks' : `${formatNumber(i.usedPercent)}% of its limit`;
}

function subject(i: OutlookItem) {
  const name = <MiddleTruncate text={i.subject} />;
  if (i.kind === 'STORAGE' || !i.subjectId) return name;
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

const columns = (now: number): Column<OutlookItem>[] => [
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
    accessor: (i) => i.cluster.name,
    cell: (i) => (
      <Link to={`/clusters/${i.cluster.id}`} className={linkClasses.link}>
        {i.cluster.name}
      </Link>
    ),
    kind: 'identifier',
    priority: 'high',
  },
];

/** What could not be told, so that a short list is not taken for a clean one. */
function unknowns(v: OutlookView): string {
  return [
    v.storageNotKnown > 0 && `storage of ${formatNumber(v.storageNotKnown)} not known yet`,
    v.notChecked > 0 && `${formatNumber(v.notChecked)} late groups not checked`,
  ]
    .filter(Boolean)
    .join(' · ');
}

function Nothing({ view }: Readonly<{ view: OutlookView }>) {
  const open = unknowns(view);
  return open ? (
    <EmptyState kind="empty" title="Nothing found so far" description={`Still open: ${open}.`} />
  ) : (
    <EmptyState
      kind="empty"
      title="Nothing runs out"
      description="No unread message expires and no storage fills up."
    />
  );
}

/** What the estate loses or runs out of, the most urgent first. */
export function OutlookPage() {
  useDisplayZone();
  const now = useServerNow(60_000);
  const outlook = useOutlook();
  const v = outlook.data;
  const cols = useMemo(() => columns(now), [now]);
  const open = v ? unknowns(v) : '';
  return (
    <Page fill>
      <PageHeader title="Outlook" description="What is lost or runs out unless somebody acts." />
      {v && v.items.length > 0 && open && (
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
        data={v?.items ?? []}
        rowKey={(i) => `${i.kind}:${i.cluster.id}:${i.subjectId ?? i.subject}`}
        loading={outlook.isPending}
        error={
          outlook.isError ? <ErrorState error={outlook.error} onRetry={() => void outlook.refetch()} /> : undefined
        }
        empty={v ? <Nothing view={v} /> : undefined}
      />
    </Page>
  );
}
