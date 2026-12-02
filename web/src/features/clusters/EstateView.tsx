import { useMemo, useState, type ReactNode } from 'react';
import { Button, Select, TextInput } from '@mantine/core';
import { useDebouncedCallback } from '@mantine/hooks';
import { Link, useNavigate, useSearch } from '@tanstack/react-router';

import { BacklogDrawer, type BacklogTarget } from '../../kernel/backlog/BacklogDrawer.tsx';
import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import { useCan } from '../../kernel/auth/useCan.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { CapabilityGate } from '../../ui/CapabilityGate.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { Section } from '../../ui/Section.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useClusters, useEnvironments, useEstateSubscriptions, type EstateSubscription } from './api.ts';
import { clusterColumns, estateSubscriptionColumns } from './estateColumns.tsx';

const PAGE_SIZE = 50;

interface EstateSearch {
  q?: string;
  cluster?: string;
  sort?: string;
  page?: number;
}

const rowKey = (r: EstateSubscription) => `${r.cluster.id}:${r.subscription.id}`;

/** An estate with no cluster yet: what a cluster is, and the way to add one (the Dashboard and Clusters). */
function NoClusters({ action }: Readonly<{ action: ReactNode }>) {
  return (
    <EmptyState
      kind="empty"
      title="No clusters yet"
      description="A cluster is a set of brokers of one system, such as Apache Kafka or ActiveMQ Artemis, that Rahdar watches and manages together. Register the first one: choose its system, give the addresses Rahdar should connect to, and check the connection before saving. It appears here and in the cluster switcher once it is saved."
      action={action}
    />
  );
}

/** The estate's subscriptions: filter and page in the URL, one row per subscription with its cluster. */
function EstateSubscriptions({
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
    <Section
      title="Subscriptions"
      description="Every subscription of every cluster you may read. Open a row’s menu to browse, pause or purge it on its own cluster."
    >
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
    </Section>
  );
}

/**
 * Register cluster, the estate's way to add one: kept visible and disabled, with the reason, for an operator
 * without `cluster:write` on Rahdar; offered while grants are still loading.
 */
function RegisterCluster({ variant = 'filled' }: Readonly<{ variant?: 'filled' | 'default' }>) {
  const { can, loading } = useCan();
  const denied = !loading && !can('cluster:write');
  return (
    <CapabilityGate
      what="registering a cluster"
      verdict={
        denied
          ? { kind: 'blocked', reason: 'Registering a cluster needs the cluster:write permission on Rahdar.' }
          : { kind: 'allowed', uncertain: false }
      }
    >
      {denied ? (
        <Button variant={variant} disabled>
          Register cluster
        </Button>
      ) : (
        <Button component={Link} to="/clusters/new" variant={variant}>
          Register cluster
        </Button>
      )}
    </CapabilityGate>
  );
}

/**
 * The Dashboard's content (`estate.dashboard`): the subscriptions across every cluster the viewer may read. With
 * no cluster it explains what a cluster is and offers to register one. `HomeView` owns the page and its h1.
 */
export function EstateDashboard() {
  const clusters = useClusters();
  if (clusters.isPending) return <LoadingState label="Loading clusters" blockSize="24rem" />;
  if (clusters.isError) return <ErrorState error={clusters.error} onRetry={() => void clusters.refetch()} />;
  if (clusters.data.length === 0) return <NoClusters action={<RegisterCluster />} />;
  const silent = clusters.data.filter((c) => c.health === 'UNKNOWN').map((c) => c.name);
  return (
    <EstateSubscriptions silent={silent} clusterNames={clusters.data.map((c) => ({ value: c.id, label: c.name }))} />
  );
}

/**
 * The estate's Clusters page: every cluster of every connected system with comparable health, read the same way
 * for every system, and Register cluster as the page's one primary action (cluster-registration spec).
 */
export function ClustersPage() {
  const clusters = useClusters();
  const environments = useEnvironments();
  const zone = useDisplayZone();
  const byId = useMemo(() => new Map((environments.data ?? []).map((e) => [e.id, e])), [environments.data]);
  const columns = useMemo(() => clusterColumns(byId, zone), [byId, zone]);

  let body: ReactNode;
  if (clusters.isPending) body = <LoadingState label="Loading clusters" blockSize="24rem" />;
  else if (clusters.isError) body = <ErrorState error={clusters.error} onRetry={() => void clusters.refetch()} />;
  else if (clusters.data.length === 0) body = <NoClusters action={<RegisterCluster />} />;
  else {
    const silent = clusters.data.filter((c) => c.health === 'UNKNOWN').map((c) => c.name);
    body = (
      <>
        {silent.length > 0 ? (
          <Notice tone="warning" title="Some clusters are not answering">
            Rahdar has no answer from the brokers of {silent.join(', ')}; {silent.length === 1 ? 'its' : 'their'} health
            is unknown until they answer. The rest are shown.
          </Notice>
        ) : null}
        <DataTable
          variant="static"
          label="Clusters"
          storageKey="estate.clusters"
          columns={columns}
          data={clusters.data}
          rowKey={(c) => c.id}
          empty={<EmptyState kind="empty" title="No clusters yet" description="Register a cluster to see it here." />}
        />
      </>
    );
  }

  return (
    <Page>
      <PageHeader
        title="Clusters"
        description="Every cluster of every connected system you may read. Health is read the same way for every system, from each cluster’s conditions."
        actions={clusters.data && clusters.data.length > 0 ? <RegisterCluster /> : undefined}
      />
      {body}
    </Page>
  );
}
