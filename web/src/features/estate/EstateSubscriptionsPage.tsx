import { useMemo, useState } from 'react';
import { Select, TextInput } from '@mantine/core';
import { useDebouncedCallback } from '@mantine/hooks';
import { useNavigate, useSearch } from '@tanstack/react-router';

import { BacklogDrawer, type BacklogTarget } from '../../kernel/backlog/BacklogDrawer.tsx';
import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { NoClusters, RegisterCluster, useClusters } from '../clusters/index.ts';
import { useEstateSubscriptions, type EstateSubscription } from './api.ts';
import type { EstateSearch } from './search.ts';
import { estateSubscriptionColumns } from './subscriptionColumns.tsx';

const PAGE_SIZE = 50;

const rowKey = (r: EstateSubscription) => `${r.cluster.id}:${r.subscription.id}`;

function SubscriptionsGrid({
  silent,
  clusterNames,
}: Readonly<{ silent: string[]; clusterNames: { value: string; label: string }[] }>) {
  const search = useSearch({ strict: false }) as EstateSearch;
  const navigate = useNavigate();
  const [filter, setFilter] = useState(search.q ?? '');
  const page = search.page ?? 1;
  const query = useEstateSubscriptions({ ...search, page, size: PAGE_SIZE });
  const [backlogOf, setBacklogOf] = useState<BacklogTarget | null>(null);
  const columns = useMemo(
    () =>
      estateSubscriptionColumns((row) =>
        setBacklogOf({ clusterId: row.cluster.id, id: row.subscription.id, name: row.subscription.name }),
      ),
    [],
  );

  const write = (patch: EstateSearch) =>
    void navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({ ...prev, page: undefined, ...patch }),
    });
  const writeFilter = useDebouncedCallback((q: string) => write({ q: q || undefined }), 250);
  const typeFilter = (q: string) => {
    setFilter(q);
    writeFilter(q);
  };
  // Cancelling first: a write still waiting on the debounce would put the old filter back.
  const clearFilters = () => {
    writeFilter.cancel();
    setFilter('');
    write({ q: undefined, cluster: undefined });
  };

  const rows = query.data?.data ?? [];
  const filtered = Boolean(search.q || search.cluster);
  return (
    <>
      {silent.length > 0 ? (
        <Notice tone="warning" title="Some clusters are not answering">
          Subscriptions of {silent.join(', ')} are unavailable because Rahdar has no answer from{' '}
          {silent.length === 1 ? 'its' : 'their'} brokers. The rest are shown.
        </Notice>
      ) : null}
      <Toolbar
        label="Subscription filters"
        start={
          <>
            <TextInput
              label="Filter subscriptions"
              placeholder="Subscription or destination name"
              value={filter}
              onChange={(e) => typeFilter(e.currentTarget.value)}
              w="17.5rem"
              size="xs"
            />
            <Select
              label="Cluster"
              data={clusterNames}
              value={search.cluster ?? null}
              onChange={(cluster) => write({ cluster: cluster ?? undefined })}
              placeholder="All clusters"
              clearable
              size="xs"
              w="14rem"
            />
          </>
        }
      />
      <DataTable
        label="Subscriptions"
        storageKey="estate.subscriptions"
        height={{ maxRows: 15 }}
        columns={columns}
        data={rows}
        rowKey={rowKey}
        loading={query.isPending}
        error={query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : undefined}
        sort={search.sort}
        onSortChange={(sort) => write({ sort })}
        toolbar={{
          end: query.data ? (
            <Pager
              page={page}
              pageSize={PAGE_SIZE}
              total={query.data.count ?? 0}
              onChange={(next) =>
                void navigate({
                  to: '.',
                  search: (prev: Record<string, unknown>) => ({ ...prev, page: next > 1 ? next : undefined }),
                })
              }
              label="subscriptions"
            />
          ) : undefined,
        }}
        rowMenu={{
          label: (r) => r.subscription.name,
          render: (r, menu) => (
            <ResourceActions
              kind="subscription"
              clusterId={r.cluster.id}
              target={{
                id: r.subscription.id,
                kind: r.subscription.kind,
                name: r.subscription.name,
                destination: r.subscription.destination,
                snapshot: r.subscription,
              }}
              restoreFocus={menu.restoreFocus}
            />
          ),
        }}
        empty={
          filtered ? (
            <EmptyState
              kind="filtered"
              title="No subscriptions match this filter"
              description="Subscriptions may still exist on these clusters; none of them match the filter."
              onClearFilters={clearFilters}
            />
          ) : (
            <EmptyState
              kind="empty"
              title="No subscriptions yet"
              description="A subscription is where messages wait for a consumer. They appear here within a scrape tick of being created on any cluster you may read."
            />
          )
        }
      />
      <BacklogDrawer target={backlogOf} onClose={() => setBacklogOf(null)} />
    </>
  );
}

/**
 * The estate's Subscriptions page: every subscription of every cluster the viewer may read. With no cluster it
 * explains what a cluster is and offers to register one.
 */
export function EstateSubscriptionsPage() {
  const clusters = useClusters();
  let content;
  if (clusters.isPending) content = <LoadingState label="Loading clusters" blockSize="24rem" />;
  else if (clusters.isError) content = <ErrorState error={clusters.error} onRetry={() => void clusters.refetch()} />;
  else if (clusters.data.length === 0) content = <NoClusters action={<RegisterCluster />} />;
  else {
    const silent = clusters.data.filter((c) => c.health === 'UNKNOWN').map((c) => c.name);
    content = (
      <SubscriptionsGrid silent={silent} clusterNames={clusters.data.map((c) => ({ value: c.id, label: c.name }))} />
    );
  }
  return (
    <Page>
      <PageHeader
        title="Subscriptions"
        description="Every subscription of every cluster you may read. Open a row’s menu to browse, pause or purge it on its own cluster."
      />
      {content}
    </Page>
  );
}
