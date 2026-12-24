import { useEffect, useMemo, useRef, useState } from 'react';
import { Tabs, TextInput } from '@mantine/core';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';
import { useDebouncedValue } from '@mantine/hooks';

import { useRoutes, type RouteView } from './api.ts';
import type { RoutesSearch } from './feature.ts';
import { DataTable } from '../../ui/table/index.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import type { ListGap } from '../../kernel/api/paging.ts';
import { ClusterListGaps, ShortListEmpty, useCluster } from '../clusters/index.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { routeColumns } from './columns.ts';
import { CreateDivertAction } from './DivertActions.tsx';
import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import { useClusterSlot } from '../../kernel/shell/useClusterSlot.ts';
import { useFilterShortcut } from '../../kernel/keyboard/filterShortcut.ts';

const PAGE_SIZE = 200;

const NO_ROWS: never[] = [];

const routeKey = (r: RouteView) => r.id;

/** What an empty list teaches: what a route is, and where one comes from on this cluster. */
function routesIntro(hasBuilder: boolean, canCreate: boolean): string {
  const what = 'A route copies, takes or carries messages from one destination or subscription to another.';
  if (!canCreate) return what;
  return hasBuilder
    ? 'Create a divert above or declare a bridge under Builder. Applying a bridge changes how this cluster reaches other brokers.'
    : 'Create a divert above. Declaring a bridge needs the cluster configuration feature, which is not enabled here.';
}

/** Why the list has no rows: the filter, nodes that did not answer, or genuinely nothing yet. */
function RoutesEmpty({
  intro,
  gaps,
  filtered,
  unreachable,
  onClearFilters,
}: Readonly<{
  intro: string;
  gaps: readonly ListGap[];
  filtered: boolean;
  unreachable: string[];
  onClearFilters: () => void;
}>) {
  if (filtered) {
    const title = 'No route matches this filter';
    if (gaps.length > 0) {
      return <ShortListEmpty gaps={gaps} nouns="routes" title={title} onClearFilters={onClearFilters} />;
    }
    return (
      <EmptyState
        kind="filtered"
        title={title}
        description="Clear it to see every route on the cluster."
        onClearFilters={onClearFilters}
      />
    );
  }
  if (gaps.length > 0) return <ShortListEmpty gaps={gaps} nouns="routes" />;
  if (unreachable.length > 0) {
    return <EmptyState kind="unreachable" title="No routes could be listed" nodes={unreachable} />;
  }
  return <EmptyState kind="empty" title="No routes yet" description={intro} />;
}

/**
 * A cluster's routes: what copies or takes its traffic, what carries it to another broker, and
 * the tabs other features contribute through `routes.tabs` — the routing builder among them.
 *
 * <p>The routes are a live read across every serving node, merged. Which tab is open, the filter and
 * the page all live in the URL, so a routes view can be shared as it was seen.
 */
export function RoutesView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as RoutesSearch;
  const navigate = useNavigate();
  // A tab that exists for one broker system (the builder) is listed only on a cluster that runs it.
  const contributed = useClusterSlot('routes.tabs', clusterId);
  const slot = contributed.find((c) => c.id === search.tab);
  const tab: string = slot?.id ?? 'routes';

  // Switching tab drops whatever the previous tab kept in the URL, so a filter or an open editor
  // never follows the operator onto a view it does not belong to.
  const setTab = (next: string | null) =>
    navigate({
      to: '.',
      search: () => ({ tab: next && next !== 'routes' ? next : undefined }),
    });

  return (
    // A contributed tab (the builder) sizes itself; the listing fills the window.
    <Page fill={!slot}>
      <PageHeader title="Routes" description="What copies, takes or carries this cluster's messages elsewhere." />
      <Tabs value={tab} onChange={setTab}>
        <Tabs.List>
          <Tabs.Tab value="routes">Routes</Tabs.Tab>
          {contributed.map(({ id, title }) => (
            <Tabs.Tab key={id} value={id}>
              {title}
            </Tabs.Tab>
          ))}
        </Tabs.List>
      </Tabs>

      {slot ? (
        <slot.Component clusterId={clusterId} />
      ) : (
        // By tab id, not by import: the builder belongs to brokerconfig, and naming its tab adds
        // no dependency edge between the two.
        <RoutesListing clusterId={clusterId} hasBuilder={contributed.some((c) => c.id === 'builder')} />
      )}
    </Page>
  );
}

/** The Routes tab: one live, filtered, paged listing. */
function RoutesListing({ clusterId, hasBuilder }: Readonly<{ clusterId: string; hasBuilder: boolean }>) {
  // `/` focuses this view's filter (ADR-0109).
  const filterRef = useRef<HTMLInputElement>(null);
  useFilterShortcut(filterRef);
  const search = useSearch({ strict: false }) as RoutesSearch;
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

  const query = useRoutes(clusterId, { q: search.q, sort: search.sort, page, size: PAGE_SIZE });
  const { can } = useCan();
  const deleteBlocked = !can('route:write', clusterId);
  const columns = useMemo(() => routeColumns(clusterId, deleteBlocked), [clusterId, deleteBlocked]);

  const setSearch = (patch: Record<string, unknown>) =>
    navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }) });

  // A node Rahdar could not reach contributes no rows, which looks exactly like a cluster with none.
  const cluster = useCluster(clusterId);
  const unreachable = (cluster.data?.topology.nodes ?? [])
    .flatMap((n) => n.endpoints)
    .filter((e) => e.lastError)
    .map((e) => e.name);
  // Creating a route is offered only where the cluster's system has a kind of route it can create.
  const mayCreateRoute = cluster.data?.kinds.some((k) => k.resourceClass === 'ROUTE' && k.verbs.includes('create'));

  const total = query.data?.count ?? 0;
  const gaps = query.data?.gaps ?? [];

  return (
    <>
      <Toolbar
        label="Route filters"
        start={
          <TextInput
            ref={filterRef}
            label="Filter by destination or name"
            placeholder="Destination or route name"
            value={filter}
            onChange={(e) => setFilter(e.currentTarget.value)}
            w="17.5rem"
            size="xs"
          />
        }
        primary={mayCreateRoute ? <CreateDivertAction clusterId={clusterId} /> : undefined}
      />

      <ClusterListGaps clusterId={clusterId} gaps={gaps} empty={query.data?.data.length === 0 && !search.q} />
      <DataTable
        label="Routes"
        storageKey="routing.routes"
        paged={total > (query.data?.data.length ?? 0)}
        height="fill"
        columns={columns}
        data={query.data?.data ?? NO_ROWS}
        sort={search.sort}
        onSortChange={(sort) => setSearch({ sort, page: undefined })}
        rowKey={routeKey}
        loading={query.isPending}
        error={query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : undefined}
        toolbar={{
          // Not before the first page lands: "No routes" while loading would claim there are none.
          // Nor when the list may be short: none that can be seen is not none.
          end:
            query.data && (total > 0 || gaps.length === 0) ? (
              <Pager
                page={page}
                pageSize={PAGE_SIZE}
                total={total}
                onChange={(next) => setSearch({ page: next > 1 ? next : undefined })}
                label="routes"
              />
            ) : undefined,
        }}
        rowMenu={{
          label: (r) => r.name,
          render: (r, menu) => (
            <ResourceActions
              kind="route"
              clusterId={clusterId}
              target={{ id: r.id, kind: r.kind, name: r.name, snapshot: r }}
              restoreFocus={menu.restoreFocus}
            />
          ),
        }}
        empty={
          <RoutesEmpty
            gaps={gaps}
            intro={routesIntro(hasBuilder, Boolean(mayCreateRoute))}
            filtered={Boolean(search.q)}
            unreachable={unreachable}
            // The address follows the field once typing pauses, so clearing the field clears the filter.
            onClearFilters={() => setFilter('')}
          />
        }
      />
    </>
  );
}
