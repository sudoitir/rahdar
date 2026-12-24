import { nameOf, refOf } from '../../kernel/api/resourceId.ts';
import { useEffect, useMemo, useState, useRef } from 'react';
import { Button, TextInput } from '@mantine/core';
import { Link, useNavigate, useParams, useSearch } from '@tanstack/react-router';
import { useDebouncedValue } from '@mantine/hooks';

import {
  useDestinations,
  useConnections,
  useConsumers,
  useProducers,
  useChannels,
  type DestinationView,
  type ConnectionView,
  type ConsumerView,
  type ProducerView,
  type ChannelView,
} from './api.ts';
import { type ListGap, type PagedView, type ResourceParams } from '../../kernel/api/paging.ts';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { ClusterListGaps, ShortListEmpty, useCluster } from '../clusters/index.ts';
import { resourceColumns, type ColumnDeps } from './columns.tsx';
import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import type { ActionKind, ActionTargets } from '../../kernel/actions/types.ts';
import type { ApiError } from '../../kernel/api/request.ts';
import type { UseQueryResult } from '@tanstack/react-query';
import { useCan } from '../../kernel/auth/useCan.ts';
import type { ResourceSearch } from '../../kernel/routing/search.ts';
import { RequestButton } from './RequestButton.tsx';
import { inSentence, verbRefusal } from '../../kernel/auth/kindVerbs.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { destinationKindLabelOf, joinedPlurals } from './destinationKind.ts';
import { useClusterSlot } from '../../kernel/shell/useClusterSlot.ts';
import { featureStatus } from '../../kernel/shell/useClusterFeature.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { useFilterShortcut } from '../../kernel/keyboard/filterShortcut.ts';

const PAGE_SIZE = 200;

/** A view row's reference: the view carries the id and kind, and its name is the id's last segment. */
const refOfView = (r: { id: string }) => refOf(r.id);

type Kind = 'destinations' | 'consumers' | 'channels' | 'connections' | 'producers';

interface KindConfig<T> {
  hook: (id: string, p: ResourceParams) => UseQueryResult<PagedView<T>, ApiError>;
  columns: (deps: ColumnDeps) => Column<T>[];
  rowKey: (row: T) => string;
  filter: string;
  noun: string;
  /** What one is and how one comes to exist: what an empty view teaches. */
  about: string;
  /** What the view lists, for the page's description. */
  summary: string;
  /** The row's menu (ADR-0107): which resource it is, and how the row names itself. */
  menu: RowMenuConfig<T>;
}

/** What a grid row's action menu is about. */
interface RowMenuConfig<T> {
  kind: ActionKind;
  target: (row: T) => ActionTargets[ActionKind];
  label: (row: T) => string;
}

const CONFIG: {
  destinations: KindConfig<DestinationView>;
  consumers: KindConfig<ConsumerView>;
  channels: KindConfig<ChannelView>;
  connections: KindConfig<ConnectionView>;
  producers: KindConfig<ProducerView>;
} = {
  destinations: {
    hook: useDestinations,
    columns: resourceColumns.destinations,
    rowKey: (r) => `${r.nodeId}:${r.name}`,
    filter: 'Destination name',
    noun: 'destination',
    summary: 'Destinations with their subscriptions and messages, read live from each node.',
    about:
      'A destination is a named place that producers send to; the broker routes each message to the subscriptions bound to it. One appears when a subscription is created or a producer first sends to it.',
    menu: {
      kind: 'destination',
      target: (r) => ({ ...refOfView(r), snapshot: r }),
      label: (r) => r.name,
    },
  },
  consumers: {
    hook: useConsumers,
    columns: resourceColumns.consumers,
    rowKey: (r) => `${r.nodeId}:${r.id}`,
    filter: 'Subscription name or channel id',
    noun: 'consumer',
    summary: 'Consumers attached to a subscription, read live from each node.',
    about:
      'A consumer is a client attached to a subscription and receiving its messages. There are none while no client is attached; one appears as soon as a client attaches.',
    menu: {
      kind: 'consumer',
      target: (r) => ({
        ...refOfView(r),
        nodeId: r.nodeId,
        nodeName: r.nodeName,
        subscription: r.subscription,
        channel: nameOf(r.channel),
        snapshot: r,
      }),
      label: (r) => `${nameOf(r.subscription) || 'consumer'} (${nameOf(r.id) || 'no id'})`,
    },
  },
  channels: {
    hook: useChannels,
    columns: resourceColumns.channels,
    rowKey: (r) => `${r.nodeId}:${r.id}`,
    filter: 'Channel id, connection id or user',
    noun: 'channel',
    summary: 'Client channels, read live from each node.',
    about:
      "A channel is a client's unit of work on a connection; it owns that client's producers and consumers. There are none while no client is connected; one appears when a client opens a channel.",
    menu: {
      kind: 'channel',
      target: (r) => ({
        ...refOfView(r),
        nodeId: r.nodeId,
        nodeName: r.nodeName,
        connection: nameOf(r.connection),
        snapshot: r,
      }),
      label: (r) => nameOf(r.id) || 'channel',
    },
  },
  connections: {
    hook: useConnections,
    columns: resourceColumns.connections,
    rowKey: (r) => `${r.nodeId}:${r.id}`,
    filter: 'Remote address, client id or connection id',
    noun: 'connection',
    summary: 'Client connections, read live from each node.',
    about:
      "A connection is a client's network link to a broker node. There are none while no client is connected; one appears when a client connects to a node's acceptor.",
    menu: {
      kind: 'connection',
      target: (r) => ({
        ...refOfView(r),
        nodeId: r.nodeId,
        nodeName: r.nodeName,
        snapshot: r,
      }),
      label: (r) => r.clientId || r.remoteAddress || nameOf(r.id) || 'connection',
    },
  },
  producers: {
    hook: useProducers,
    columns: resourceColumns.producers,
    rowKey: (r) => `${r.nodeId}:${r.id}`,
    filter: 'Destination, producer name or channel id',
    noun: 'producer',
    summary: 'Producers sending to a destination, read live from each node.',
    about:
      "A producer is a client's sender to a destination. There are none while no client holds one open; one appears when a client creates a producer on a channel.",
    menu: {
      kind: 'producer',
      target: (r) => ({
        ...refOfView(r),
        nodeId: r.nodeId,
        nodeName: r.nodeName,
        destination: r.destination,
        channel: nameOf(r.channel),
        snapshot: r,
      }),
      label: (r) => r.clientId || nameOf(r.destination) || nameOf(r.id) || 'producer',
    },
  },
};

/** The nodes of the cluster whose last scrape failed: rows they would have held are absent, not zero. */
function useUnreachableNodes(clusterId: string): string[] {
  const cluster = useCluster(clusterId);
  return (cluster.data?.topology.nodes ?? [])
    .flatMap((n) => n.endpoints)
    .filter((e) => e.lastError)
    .map((e) => e.name);
}

/** Why the grid is empty: the filter, nodes that did not answer, or genuinely nothing right now. */
function ResourceEmpty({
  noun,
  gaps,
  about,
  filterText,
  unreachable,
  reach,
  perNode,
  onClearFilter,
}: Readonly<{
  noun: string;
  gaps: readonly ListGap[];
  about: string;
  filterText: string;
  unreachable: string[];
  /** How the caller reaches this resource on the cluster; only destinations are owned by teams. */
  reach: 'grant' | 'teams' | 'none' | 'unknown';
  /** False when the page names one kind read as a single cluster, such as a topic. */
  perNode: boolean;
  onClearFilter: () => void;
}>) {
  const nouns = `${noun}s`;
  if (filterText) {
    const title = `No ${noun} matches "${filterText}"`;
    if (gaps.length > 0) {
      return <ShortListEmpty gaps={gaps} nouns={nouns} title={title} onClearFilters={onClearFilter} />;
    }
    return (
      <EmptyState
        kind="filtered"
        title={title}
        description={`There may still be ${nouns} on this cluster; none of them match this filter.`}
        onClearFilters={onClearFilter}
      />
    );
  }
  if (gaps.length > 0 && reach !== 'none') {
    const title = reach === 'teams' ? `No ${nouns} in your teams on this cluster` : undefined;
    return <ShortListEmpty gaps={gaps} nouns={nouns} title={title} />;
  }
  if (unreachable.length > 0) {
    return (
      <EmptyState
        kind="unreachable"
        title={
          unreachable.length === 1
            ? `${unreachable[0]} could not be reached`
            : `${unreachable.length} nodes could not be reached`
        }
        description={`There may be ${nouns} here that Rahdar cannot currently see. ${
          unreachable.length === 1 ? 'This node' : 'These nodes'
        } did not answer the last scrape, so this is an incomplete view rather than an empty cluster.`}
        nodes={unreachable}
      />
    );
  }
  if (reach === 'none') {
    return (
      <EmptyState
        kind="empty"
        title="You're not in any team on this cluster"
        description={`${nouns.charAt(0).toUpperCase()}${nouns.slice(1)} here belong to teams, and you are in none that owns ${nouns} on this cluster. Ask a platform administrator to add you to a team.`}
      />
    );
  }
  return (
    <EmptyState
      kind="empty"
      title={reach === 'teams' ? `No ${nouns} in your teams on this cluster` : `No ${nouns} right now`}
      description={
        perNode ? `${about} This view is a live read across every serving node, one request per node per load.` : about
      }
    />
  );
}

/** Whether the create button works: refused for the cluster, allowed by a permission, or blocked for want of one. */
function createGateOf(refusal: string | undefined, allowed: boolean, noun: string): GateVerdict {
  if (refusal) return { kind: 'blocked', reason: refusal };
  if (allowed) return { kind: 'allowed', uncertain: false };
  return { kind: 'blocked', reason: `Creating a ${noun} needs the destination:create permission.` };
}

/** The columns the page's text filter searches and whose values other rows share, so a cell can filter by its value. */
const SEARCHED: Record<Kind, string[]> = {
  destinations: [],
  consumers: ['subscription'],
  producers: ['destination', 'client'],
  channels: ['conn', 'user'],
  connections: ['client'],
};

/** The remaining five cross-node views, all from one column-spec-driven grid (ADR-0017). */
export function ResourceView({ kind }: Readonly<{ kind: Kind }>) {
  // `/` focuses this view's filter (ADR-0109).
  const filterRef = useRef<HTMLInputElement>(null);
  useFilterShortcut(filterRef);
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as ResourceSearch;
  const navigate = useNavigate();
  const config = CONFIG[kind] as unknown as KindConfig<{ nodeName: string }>;

  const [filter, setFilter] = useState(search.q ?? '');
  const [debounced] = useDebouncedValue(filter, 250);
  const page = search.page ?? 1;

  useEffect(() => {
    if ((search.q ?? '') === debounced) return;
    void navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({
        ...prev,
        q: debounced || undefined,
        page: undefined,
      }),
    });
  }, [debounced, navigate, search.q]);

  const query = config.hook(clusterId, {
    q: search.q,
    sort: search.sort,
    page,
    size: PAGE_SIZE,
  });
  const unreachable = useUnreachableNodes(clusterId);
  const { reach, can, createPatterns } = useCan();
  const [createOpen, setCreateOpen] = useState(false);
  // A system with a destination form contributes it. A system none of whose destination kinds can be created says
  // so on a disabled button, instead of offering a form that cannot work; one with neither gets no button.
  const createSlot = useClusterSlot('destinations.create', kind === 'destinations' ? clusterId : undefined);
  const cluster = useCluster(clusterId);
  const destinationKinds = (cluster.data?.kinds ?? []).filter((k) => k.resourceClass === 'DESTINATION');
  // One destination kind uses that kind's label (Topics, New topic). Artemis and RabbitMQ keep the role words.
  const kindLabel = kind === 'destinations' ? destinationKindLabelOf(cluster.data) : undefined;
  const subscriptionKinds = (cluster.data?.kinds ?? []).filter((k) => k.resourceClass === 'SUBSCRIPTION');
  const nodeCount = cluster.data?.topology.nodes.length ?? 0;
  // The title is the navigation's word for the page ("Destinations"); the description names the kinds it holds.
  const title = kind.charAt(0).toUpperCase() + kind.slice(1);
  const createName = kindLabel ? `New ${inSentence(kindLabel.singular)}` : 'New destination';
  const noun = kindLabel ? inSentence(kindLabel.singular) : config.noun;
  const createRefusal =
    cluster.data?.system && destinationKinds.length > 0 && !destinationKinds.some((k) => k.verbs.includes('create'))
      ? verbRefusal(cluster.data.system.name, destinationKinds[0].label, 'create')
      : undefined;
  // A cluster whose ledger says it cannot manage destinations is not offered the control (ADR-0258).
  const manageStatus = featureStatus(cluster.data?.features, FEATURE.destinationsManage, clusterId);
  const offerCreate =
    kind === 'destinations' &&
    (manageStatus.visible || !manageStatus.known) &&
    (createSlot.length > 0 || createRefusal !== undefined);
  const mayCreate = can('destination:create', clusterId) || (createPatterns(clusterId, 'destination')?.length ?? 0) > 0;
  const permitted = createGateOf(createRefusal, mayCreate, noun);
  const createGate = permitted.kind === 'allowed' ? (manageStatus.refusal ?? permitted) : permitted;

  const fetchedAt = query.dataUpdatedAt > 0 ? query.dataUpdatedAt : null;
  const system = cluster.data?.system?.id;
  const columns = useMemo(
    () => config.columns({ clusterId, fetchedAt, system, oneKind: kindLabel !== undefined }),
    [config, clusterId, fetchedAt, system, kindLabel],
  );

  const cellFilters = Object.fromEntries(
    SEARCHED[kind].map((id) => [
      id,
      (row: { nodeName: string }) => {
        const label = String(columns.find((c) => c.id === id)?.accessor(row) ?? '');
        return label && label !== search.q ? { label, loose: true, apply: () => setFilter(label) } : undefined;
      },
    ]),
  );

  const setSort = (sort: string | undefined) =>
    navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({ ...prev, sort, page: undefined }),
    });
  const closeCreate = () => {
    setCreateOpen(false);
    if (search.create) {
      void navigate({
        to: '.',
        search: (prev: Record<string, unknown>) => ({ ...prev, create: undefined, createKind: undefined }),
      });
    }
  };
  const setPage = (next: number) =>
    navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({ ...prev, page: next > 1 ? next : undefined }),
    });

  const rows = query.data?.data ?? [];
  const total = query.data?.count ?? 0;
  const gaps = query.data?.gaps ?? [];

  return (
    <Page fill>
      <PageHeader
        title={title}
        description={
          kindLabel ? (
            <>
              {kindLabel.plural}, read live{nodeCount > 1 ? ', one row for each broker that holds one' : ''}.
              {subscriptionKinds.length > 0 ? (
                <>
                  {' '}
                  {joinedPlurals(subscriptionKinds.map((k) => k.label))} are under{' '}
                  <Link to={`/clusters/${clusterId}/subscriptions`} className={linkClasses.link}>
                    Subscriptions
                  </Link>
                  .
                </>
              ) : null}
            </>
          ) : (
            config.summary
          )
        }
      />
      <Toolbar
        label={`${title} filters`}
        start={
          <TextInput
            ref={filterRef}
            label={`Filter ${title.toLowerCase()}`}
            placeholder={kindLabel ? `${kindLabel.singular} name` : config.filter}
            value={filter}
            onChange={(e) => setFilter(e.currentTarget.value)}
            w="17.5rem"
            size="xs"
          />
        }
        primary={
          offerCreate ? (
            <>
              {createRefusal ? null : <RequestButton clusterId={clusterId} type="destination" noun={noun} />}
              <PermissionGate verdict={createGate} what={`creating a ${noun}`}>
                <Button size="xs" disabled={createGate.kind === 'blocked'} onClick={() => setCreateOpen(true)}>
                  {createName}
                </Button>
              </PermissionGate>
            </>
          ) : undefined
        }
      />

      <ClusterListGaps clusterId={clusterId} gaps={gaps} empty={rows.length === 0 && !search.q} />
      <DataTable
        label={title}
        storageKey={`resources.${kind}`}
        height="fill"
        columns={columns}
        data={rows}
        loading={query.isPending}
        error={query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : undefined}
        sort={search.sort}
        onSortChange={setSort}
        rowKey={config.rowKey}
        paged={total > rows.length}
        cellFilters={cellFilters}
        toolbar={{
          // Not before the first page lands: "No destinations" while loading would claim there are none.
          // Nor when the list may be short: none that can be seen is not none.
          end:
            query.data && (total > 0 || gaps.length === 0) ? (
              <Pager
                page={page}
                pageSize={PAGE_SIZE}
                total={total}
                onChange={setPage}
                label={
                  kindLabel
                    ? `${inSentence(kindLabel.plural)}${nodeCount > 1 ? ' (rows, one per broker)' : ''}`
                    : `${config.noun}s`
                }
              />
            ) : undefined,
        }}
        rowMenu={{
          label: config.menu.label,
          render: (row, menu) => (
            <ResourceActions
              kind={config.menu.kind}
              clusterId={clusterId}
              target={config.menu.target(row)}
              restoreFocus={menu.restoreFocus}
            />
          ),
        }}
        empty={
          <ResourceEmpty
            noun={noun}
            gaps={gaps}
            about={
              kindLabel ? `A ${noun} is a destination on this cluster. Create one with ${createName}.` : config.about
            }
            filterText={search.q ?? ''}
            unreachable={unreachable}
            reach={kind === 'destinations' ? reach('destination:read', clusterId) : 'grant'}
            perNode={!kindLabel}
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
      {createSlot.map(({ id, Component }) => (
        <Component
          key={`${id}:${search.create ?? ''}`}
          clusterId={clusterId}
          opened={createOpen || (search.create !== undefined && createGate.kind === 'allowed')}
          onClose={closeCreate}
          name={search.create}
        />
      ))}
    </Page>
  );
}
