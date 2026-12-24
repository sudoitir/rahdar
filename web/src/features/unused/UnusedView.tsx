import { useMemo } from 'react';
import { Text } from '@mantine/core';
import { useParams } from '@tanstack/react-router';

import { ResourceLink } from '../../kernel/actions/index.ts';
import { refOf } from '../../kernel/api/resourceId.ts';
import { absoluteLabel, clockLabel, elapsedLabel, useServerNow } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { formatNumber } from '../../ui/number.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { useUnused, type UnusedItem, type UnusedView as Unused } from './api.ts';

function columns(now: number, topics: boolean): Column<UnusedItem>[] {
  return [
    {
      id: 'name',
      header: 'Name',
      accessor: (i) => i.name,
      cell: (i) =>
        i.id ? (
          <ResourceLink kind={topics ? 'destination' : 'subscription'} target={refOf(i.id)}>
            {i.name}
          </ResourceLink>
        ) : (
          i.name
        ),
      kind: 'identifier',
      priority: 'essential',
    },
    {
      id: 'since',
      header: 'Last used',
      description: 'The last message sent or read, or the last consumer attached',
      accessor: (i) => i.since,
      cell: (i) => {
        const days = elapsedLabel(now - Date.parse(i.since));
        return (
          <span title={absoluteLabel(i.since)}>{i.everUsed ? `${days} ago` : `Never in the ${days} watched`}</span>
        );
      },
      kind: 'text',
      priority: 'essential',
    },
    {
      id: 'waiting',
      header: 'Messages left',
      description: 'Deleting it loses them',
      accessor: (i) => i.waiting ?? -1,
      cell: (i) => (i.waiting === null || i.waiting === undefined ? 'Not counted' : formatNumber(i.waiting)),
      kind: 'number',
      priority: 'high',
    },
  ];
}

/** Why the list is empty: nothing is unused, or nothing could be told yet. */
function Nothing({ view: v }: Readonly<{ view: Unused }>) {
  if (v.judged === 0) {
    return (
      <EmptyState
        kind="empty"
        title="Nothing to check yet"
        description="Its topics and queues have not been read yet."
      />
    );
  }
  return v.notKnown > 0 ? (
    <EmptyState
      kind="empty"
      title="None found yet"
      description={`${formatNumber(v.notKnown)} of ${formatNumber(v.judged)} cannot be judged: watched for under ${v.quietDays} days, or not fully visible.`}
    />
  ) : (
    <EmptyState
      kind="empty"
      title="Everything is in use"
      description={`Each one checked was used in the last ${v.quietDays} days.`}
    />
  );
}

/** What nothing uses, longest first. It never claims more than was watched: what could not be judged is counted. */
export function UnusedView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  useDisplayZone();
  const now = useServerNow(60_000);
  const unused = useUnused(clusterId);
  const v = unused.data;
  const topics = v?.topics ?? false;
  const cols = useMemo(() => columns(now, topics), [now, topics]);
  return (
    <Page fill>
      <PageHeader title="Unused" description="Nothing sent, read or attached for 35 days or more." />
      {v?.topics && v.unused.length > 0 && (
        <Notice tone="warning" title="Readers without a consumer group are not seen">
          Ask the owner before you delete a topic.
        </Notice>
      )}
      {v && v.unused.length > 0 && (
        <Toolbar
          label="What was checked"
          start={
            <Text size="xs" c="dimmed">
              {formatNumber(v.unused.length)} of {formatNumber(v.judged)} unused
              {v.notKnown > 0 && ` · ${formatNumber(v.notKnown)} not known`} · checked {clockLabel(v.at)}
            </Text>
          }
        />
      )}
      <DataTable
        label="Unused topics and queues"
        storageKey="unused"
        height="fill"
        columns={cols}
        data={v?.unused ?? []}
        rowKey={(i) => i.id ?? i.name}
        loading={unused.isPending}
        error={unused.isError ? <ErrorState error={unused.error} onRetry={() => void unused.refetch()} /> : undefined}
        empty={v ? <Nothing view={v} /> : undefined}
      />
    </Page>
  );
}
