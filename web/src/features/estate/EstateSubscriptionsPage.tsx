import { useMemo, useState } from 'react';
import { Select, TextInput } from '@mantine/core';
import { useDebouncedCallback } from '@mantine/hooks';
import { Link, useNavigate, useSearch } from '@tanstack/react-router';

import { unreadable } from '../../kernel/api/unreadable.ts';
import { BacklogDrawer, type BacklogTarget } from '../../kernel/backlog/BacklogDrawer.tsx';
import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { ListGapNotice } from '../../ui/ListGapNotice.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { NoClusters, RegisterCluster, ShortListEmpty, useClusters } from '../clusters/index.ts';
import { useEstateSubscriptions, type EstateSubscription } from './api.ts';
import type { EstateSearch } from './search.ts';
import { estateSubscriptionColumns } from './subscriptionColumns.tsx';
import { nameOf } from '../../kernel/api/resourceId.ts';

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
  const gaps = query.data?.gaps ?? [];
  // A reason starts with its cluster's name. The check is the cluster's own, on its list.
  const toCheck = clusterNames.filter((c) => gaps.some((g) => g.grant && g.reason.startsWith(`${c.label}: `)));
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
      <ListGapNotice
        gaps={gaps}
        named
        open={query.isSuccess && rows.length === 0 && !filtered}
        action={
          toCheck.length > 0 ? (
            <>
              <span>Then check again on</span>
              {toCheck.map((c) => (
                <Link key={c.value} to={`/clusters/${c.value}/subscriptions`} className={linkClasses.link}>
                  {c.label}
                </Link>
              ))}
            </>
          ) : undefined
        }
      />
      <DataTable
        label="Subscriptions"
        storageKey="estate.subscriptions"
        height="fill"
        columns={columns}
        data={rows}
        rowKey={rowKey}
        paged={(query.data?.count ?? 0) > rows.length}
        cellFilters={{
          cluster: (r) =>
            search.cluster === r.cluster.id
              ? undefined
              : { label: r.cluster.name, apply: () => write({ cluster: r.cluster.id }) },
          destination: (r) => {
            const label = nameOf(r.subscription.destination);
            return label && label !== search.q ? { label, loose: true, apply: () => typeFilter(label) } : undefined;
          },
        }}
        loading={query.isPending}
        error={query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : undefined}
        sort={search.sort}
        onSortChange={(sort) => write({ sort })}
        toolbar={{
          // Not when the list may be short and shows none: none that can be seen is not none.
          end:
            query.data && (rows.length > 0 || gaps.length === 0) ? (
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
          gaps.length > 0 ? (
            <ShortListEmpty
              gaps={gaps}
              nouns="subscriptions"
              title={filtered ? 'No subscriptions match this filter' : undefined}
              onClearFilters={filtered ? clearFilters : undefined}
            />
          ) : filtered ? (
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
              description="They appear here moments after they are created on any cluster you may read."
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
  else if (!clusters.data || unreadable(clusters))
    content = <ErrorState error={clusters.error} onRetry={() => void clusters.refetch()} />;
  else if (clusters.data.length === 0) content = <NoClusters action={<RegisterCluster />} />;
  else {
    const silent = clusters.data.filter((c) => c.health === 'UNKNOWN').map((c) => c.name);
    content = (
      <SubscriptionsGrid silent={silent} clusterNames={clusters.data.map((c) => ({ value: c.id, label: c.name }))} />
    );
  }
  return (
    <Page fill>
      <PageHeader title="Subscriptions" description="Subscriptions of the clusters you may read." />
      {content}
    </Page>
  );
}
