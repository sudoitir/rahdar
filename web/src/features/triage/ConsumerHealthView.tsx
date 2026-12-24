import { useEffect, useMemo, useState, useRef } from 'react';
import { Text, TextInput } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';

import type { ListGap } from '../../kernel/api/paging.ts';
import { ClusterListGaps, ShortListEmpty, useCluster } from '../clusters/index.ts';
import { useConsumerHealth, type ConsumerHealthView as HealthRow } from './api.ts';
import { consumerHealthColumns } from './columns.ts';
import { DataTable } from '../../ui/table/index.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import { nameOf, refOf } from '../../kernel/api/resourceId.ts';
import { useFilterShortcut } from '../../kernel/keyboard/filterShortcut.ts';

const PAGE_SIZE = 200;

const rowKey = (r: HealthRow) => `${r.destination}::${r.subscription}`;

/**
 * How many rows on this page need attention, in words. There is a sentence, so the line it
 * sits on keeps its height while the rows load and when there are none, unless the list may be short.
 */
function attentionWords(needing: number, rows: number, loading: boolean, short: boolean): string {
  if (loading) return 'Reading subscription health…';
  // None that can be seen is not none, and the list says so in place of its rows.
  if (rows === 0 && short) return '';
  if (needing > 0) return `${needing} of ${rows} on this page need attention`;
  return rows > 0 ? 'Nothing on this page needs attention' : 'No subscriptions on this page';
}

/** Why the grid is empty: the filter, nodes that did not answer, or genuinely nothing yet. */
function HealthEmpty({
  gaps,
  filterText,
  unreachable,
  onClearFilter,
}: Readonly<{
  gaps: readonly ListGap[];
  filterText: string | undefined;
  unreachable: string[];
  onClearFilter: () => void;
}>) {
  if (filterText) {
    const title = `No subscription matches "${filterText}"`;
    if (gaps.length > 0) {
      return <ShortListEmpty gaps={gaps} nouns="subscriptions" title={title} onClearFilters={onClearFilter} />;
    }
    return (
      <EmptyState
        kind="filtered"
        title={title}
        description="Subscriptions may still exist on this cluster; none of them match this filter."
        onClearFilters={onClearFilter}
      />
    );
  }
  if (gaps.length > 0) return <ShortListEmpty gaps={gaps} nouns="subscriptions" />;
  if (unreachable.length > 0) {
    return (
      <EmptyState
        kind="unreachable"
        title={
          unreachable.length === 1
            ? `${unreachable[0]} could not be reached`
            : `${unreachable.length} nodes could not be reached`
        }
        description={`There may be subscriptions here that Rahdar cannot currently see. ${
          unreachable.length === 1 ? 'This node' : 'These nodes'
        } did not answer the last scrape, so this view is incomplete.`}
        nodes={unreachable}
      />
    );
  }
  return (
    <EmptyState
      kind="empty"
      title="No subscriptions to report on yet"
      description="A subscription appears here moments after it is created."
    />
  );
}

/**
 * Every subscription in the cluster ranked by how badly it needs attention.
 *
 * This view exists for the question asked during an incident:
 * "which of my subscriptions have consumer trouble", and no other screen answers
 * it — Metrics charts one subscription at a time and Flow is bounded to the busiest
 * paths. Sorting, filtering and paging are URL-owned, so a triage view can be
 * pasted into a channel and reopened exactly as it was.
 */
export function ConsumerHealthView() {
  // `/` focuses this view's filter (ADR-0109).
  const filterRef = useRef<HTMLInputElement>(null);
  useFilterShortcut(filterRef);
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as {
    q?: string;
    sort?: string;
    page?: number;
  };
  const navigate = useNavigate();

  const [filter, setFilter] = useState(search.q ?? '');
  const [debounced] = useDebouncedValue(filter, 250);
  const page = search.page ?? 1;

  useEffect(() => {
    if ((search.q ?? '') === debounced) return;
    void navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({ ...prev, q: debounced || undefined, page: undefined }),
    });
  }, [debounced, navigate, search.q]);

  const query = useConsumerHealth(clusterId, {
    q: search.q,
    sort: search.sort,
    page,
    size: PAGE_SIZE,
  });

  // An empty grid has three different causes, and presenting an absence as a fact
  // is the one that misleads: a node Rahdar could not reach contributes no rows,
  // which looks exactly like a cluster whose subscriptions are all healthy.
  const cluster = useCluster(clusterId);
  const unreachable = (cluster.data?.topology.nodes ?? [])
    .flatMap((n) => n.endpoints)
    .filter((e) => e.lastError)
    .map((e) => e.name);

  const setSort = (sort: string | undefined) =>
    navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, sort, page: undefined }) });
  const setPage = (next: number) =>
    navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, page: next > 1 ? next : undefined }) });

  const system = cluster.data?.system.id;
  const columns = useMemo(() => consumerHealthColumns(system), [system]);
  const rows = query.data?.data ?? [];
  const total = query.data?.count ?? 0;
  const gaps = query.data?.gaps ?? [];
  const needingAttention = rows.filter((r) => r.severity >= 2).length;
  const unmeasured = rows.filter((r) => r.verdict === 'INSUFFICIENT_DATA').length;

  return (
    <Page fill>
      <PageHeader
        title="Consumer health"
        description="Every subscription, ranked by how far its consumers are behind."
      />
      <Toolbar
        label="Subscription filters"
        start={
          <TextInput
            ref={filterRef}
            label="Filter subscriptions"
            placeholder="Subscription or destination name"
            value={filter}
            onChange={(e) => setFilter(e.currentTarget.value)}
            w="17.5rem"
            size="xs"
          />
        }
        end={
          // Stated in words.
          <Text size="xs" c="dimmed" role="status" data-fit="" truncate maw="100%" miw={0}>
            {attentionWords(needingAttention, rows.length, query.isPending, gaps.length > 0)}
            {unmeasured > 0 ? ` · ${unmeasured} not yet measured` : ''}
          </Text>
        }
      />

      <ClusterListGaps clusterId={clusterId} gaps={gaps} empty={query.isSuccess && rows.length === 0 && !search.q} />
      <DataTable
        label="Consumer health"
        storageKey="consumer-health"
        height="fill"
        columns={columns}
        data={rows}
        loading={query.isPending}
        error={query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : undefined}
        sort={search.sort}
        onSortChange={setSort}
        rowKey={rowKey}
        paged={total > rows.length}
        cellFilters={{
          destination: (r) => {
            const label = nameOf(r.destination);
            return label && label !== search.q ? { label, loose: true, apply: () => setFilter(label) } : undefined;
          },
        }}
        toolbar={{
          // The count and position live in the pager, stated once. Not when the list may be short and shows none.
          end:
            total > 0 || gaps.length === 0 ? (
              <Pager page={page} pageSize={PAGE_SIZE} total={total} onChange={setPage} label="subscriptions" />
            ) : undefined,
        }}
        rowMenu={{
          label: (r) => r.name,
          render: (r, menu) => (
            <ResourceActions
              kind="subscription"
              clusterId={clusterId}
              target={{ ...refOf(r.subscription), destination: r.destination }}
              restoreFocus={menu.restoreFocus}
            />
          ),
        }}
        empty={
          <HealthEmpty
            gaps={gaps}
            filterText={search.q}
            unreachable={unreachable}
            onClearFilter={() => {
              setFilter('');
              void navigate({
                to: '.',
                search: (prev: Record<string, unknown>) => ({ ...prev, q: undefined, page: undefined }),
              });
            }}
          />
        }
      />
    </Page>
  );
}
