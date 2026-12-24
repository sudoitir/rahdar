import { useEffect, useMemo, useState, useRef } from 'react';
import { featureGate } from '../../kernel/auth/featureGate.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { featureStatus } from '../../kernel/shell/useClusterFeature.ts';
import { Button, Chip, Group, Text, TextInput } from '@mantine/core';
import { Link, useNavigate, useParams, useSearch } from '@tanstack/react-router';

import type { ListGap } from '../../kernel/api/paging.ts';
import { ClusterListGaps, ShortListEmpty, useCluster } from '../clusters/index.ts';
import {
  destinationOf,
  routingTypeOf,
  useFiring,
  useHealthOf,
  useListedHealth,
  useSubscription,
  useSubscriptions,
  type SubscriptionView,
} from './api.ts';
import { DataTable, focusList } from '../../ui/table/index.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { BacklogDrawer, type BacklogTarget } from '../../kernel/backlog/BacklogDrawer.tsx';
import { SubscriptionDetailDrawer } from './SubscriptionDetailDrawer.tsx';
import { CreateSubscriptionForm } from './CreateSubscriptionForm.tsx';
import { useCan } from '../../kernel/auth/useCan.ts';
import { inSentence, kafkaSubscriptionRefusal, verbRefusal } from '../../kernel/auth/kindVerbs.ts';
import { useClusterSlot } from '../../kernel/shell/useClusterSlot.ts';
import type { SubscriptionSelection } from '../../kernel/slots.ts';
import { ResourceActions } from '../../kernel/actions/ResourceActions.tsx';
import { useTitlePart } from '../../kernel/shell/pageTitle.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { useFilterShortcut } from '../../kernel/keyboard/filterShortcut.ts';
import { Split } from '../../ui/Split.tsx';
import type { SubscriptionsSearch } from './feature.ts';
import { RequestButton } from './RequestButton.tsx';
import { SubscriptionPane } from './SubscriptionPane.tsx';
import barClasses from './laneCells.module.css';
import { laneColumns, type LaneBook } from './laneColumns.ts';
import { useUrlFilter } from './listState.ts';
import { alertsOn, standingOf } from './standing.ts';
import { formatNumber } from '../../ui/number.ts';
import { useDrawnOnce } from '../../ui/useDrawnOnce.ts';

const PAGE_SIZE = 200;

/** Without a sort in the address the list is by what waits, and what is in trouble stands above it. */
const DEFAULT_SORT = '-depth';

const rowKey = (r: SubscriptionView) => `${destinationOf(r)}::${r.name}::${routingTypeOf(r)}`;

/** What the selection says, in words. `one` and `many` are the row's name mid-sentence. */
function selectionWords(
  count: number,
  total: number,
  matching: string,
  allMatching: boolean,
  one: string,
  many: string,
): string {
  if (allMatching) return `All ${formatNumber(total)} ${many}${matching} are selected.`;
  return `${formatNumber(count)} ${count === 1 ? one : many} selected`;
}

/** How many subscriptions are picked, and the actions that apply to them. */
function SelectionBar({
  count,
  total,
  matching,
  allMatching,
  canSelectAll,
  onSelectAll,
  onClear,
  one,
  many,
  children,
}: Readonly<{
  count: number;
  total: number;
  matching: string;
  allMatching: boolean;
  canSelectAll: boolean;
  onSelectAll: () => void;
  onClear: () => void;
  /** The row's name, mid-sentence: "subscription" or "group on topic". */
  one: string;
  many: string;
  children: React.ReactNode;
}>) {
  return (
    <Group gap="sm" justify="space-between" role="region" aria-label={`Selected ${many}`}>
      <Group gap="sm">
        <Text size="sm" fw="strong" role="status">
          {selectionWords(count, total, matching, allMatching, one, many)}
        </Text>
        {canSelectAll ? (
          <Button size="xs" variant="subtle" onClick={onSelectAll}>
            {`Select all ${formatNumber(total)} ${many}${matching}`}
          </Button>
        ) : null}
        <Button size="xs" variant="subtle" onClick={onClear}>
          Clear selection
        </Button>
      </Group>
      <Group gap="sm">{children}</Group>
    </Group>
  );
}

/** Why the grid is empty: the filter, nodes that did not answer, or genuinely nothing yet. */
function SubscriptionsEmpty({
  clusterId,
  gaps,
  filterText,
  marked,
  unreachable,
  reach,
  createGate,
  one,
  many,
  kafka,
  onClearFilter,
  onCreate,
}: Readonly<{
  clusterId: string;
  gaps: readonly ListGap[];
  filterText: string;
  /** Only the marked ones are asked for. */
  marked: boolean;
  unreachable: string[];
  /** How the caller reaches subscriptions on this cluster; a team member sees only theirs, and may see none. */
  reach: 'grant' | 'teams' | 'none' | 'unknown';
  /** What the header's button is offered with; null when nothing can be created here. */
  createGate: GateVerdict | null;
  /** The row's name, mid-sentence. */
  one: string;
  many: string;
  /** A Kafka cluster has no create form: a row appears from an offset or an assignment. */
  kafka: boolean;
  onClearFilter: () => void;
  onCreate: () => void;
}>) {
  const Many = many.charAt(0).toUpperCase() + many.slice(1);
  if (marked && !filterText) {
    return (
      <EmptyState
        kind="filtered"
        title={`No ${one} is marked`}
        description={`Clear the filter to see every ${one}.`}
        onClearFilters={onClearFilter}
      />
    );
  }
  if (filterText) {
    const title = `No ${one} matches "${filterText}"`;
    if (gaps.length > 0) {
      return <ShortListEmpty gaps={gaps} nouns={many} title={title} onClearFilters={onClearFilter} />;
    }
    return (
      <EmptyState
        kind="filtered"
        title={title}
        description={`Clear the filter to see every ${one}.`}
        onClearFilters={onClearFilter}
      />
    );
  }
  if (gaps.length > 0 && reach !== 'none') {
    const title = reach === 'teams' ? `No ${many} in your teams on this cluster` : undefined;
    return <ShortListEmpty gaps={gaps} nouns={many} title={title} />;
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
        description={`${
          unreachable.length === 1 ? 'This node' : 'These nodes'
        } did not answer the last scrape, so ${many} may be missing here.`}
        nodes={unreachable}
      />
    );
  }
  if (reach === 'none') {
    return (
      <EmptyState
        kind="empty"
        title="You're not in any team on this cluster"
        description={`${Many} here belong to teams, and you are in none that owns ${many} on this cluster. Ask a platform administrator to add you to a team.`}
      />
    );
  }
  return (
    <EmptyState
      kind="empty"
      title={
        reach === 'teams'
          ? `No ${many} in your teams on this cluster`
          : kafka
            ? `No ${many} yet`
            : 'No subscriptions yet'
      }
      description={
        kafka ? (
          <>
            A group appears here only after a committed offset or a live assignment. Groups with neither stay on
            Consumer groups. Topics are listed under{' '}
            <Link to={`/clusters/${clusterId}/destinations`} className={linkClasses.link}>
              Destinations
            </Link>
            .
          </>
        ) : (
          'Create one, or send to a destination that creates its own.'
        )
      }
      action={
        createGate && !kafka ? (
          <PermissionGate verdict={createGate} what="creating the first subscription">
            <Button size="xs" variant="light" disabled={createGate.kind === 'blocked'} onClick={onCreate}>
              Create the first subscription
            </Button>
          </PermissionGate>
        ) : undefined
      }
    />
  );
}

/**
 * Selection is local and belongs to the filter it was made under: a new filter is a new set of
 * subscriptions, and carrying picks across it would act on subscriptions the operator can no longer see.
 * Picks are keyed by row, holding the subscription name the bulk actions need.
 */
function useSubscriptionSelection(
  rows: SubscriptionView[],
  total: number,
  q: string | undefined,
  marked: boolean | undefined,
) {
  const [picked, setPicked] = useState<Map<string, string>>(new Map());
  const [allMatching, setAllMatching] = useState(false);
  const clearSelection = () => {
    setPicked(new Map());
    setAllMatching(false);
  };
  useEffect(() => {
    setPicked(new Map());
    setAllMatching(false);
  }, [q, marked]);
  // "All matching" is a filter, not a list of ids: the subscriptions on the other pages were never loaded.
  // Changing any one row turns it back into ids, starting from this page.
  const pageIds = () => new Map(rows.map((r) => [rowKey(r), r.id]));
  const toggleRow = (key: string) => {
    const next = allMatching ? pageIds() : new Map(picked);
    setAllMatching(false);
    if (next.has(key)) next.delete(key);
    else next.set(key, rows.find((r) => rowKey(r) === key)?.id ?? key);
    setPicked(next);
  };
  const toggleAll = (keys: string[], allSelected: boolean) => {
    const next = allMatching ? pageIds() : new Map(picked);
    setAllMatching(false);
    if (allSelected) keys.forEach((k) => next.delete(k));
    else rows.forEach((r) => next.set(rowKey(r), r.id));
    setPicked(next);
  };
  const selectedKeys: ReadonlySet<string> = allMatching ? new Set(rows.map(rowKey)) : new Set(picked.keys());
  const count = allMatching ? total : picked.size;
  const pageAllPicked = rows.length > 0 && rows.every((r) => picked.has(rowKey(r)));
  const matching = q ? ` matching "${q}"` : ' on this cluster';
  const selection: SubscriptionSelection = allMatching
    ? { kind: 'filter', q: q ?? '', total }
    : { kind: 'ids', ids: [...picked.values()] };

  return {
    picked,
    allMatching,
    setAllMatching,
    clearSelection,
    toggleRow,
    toggleAll,
    selectedKeys,
    count,
    pageAllPicked,
    matching,
    selection,
  };
}

/**
 * The headline view: every subscription across every node, in one virtualized grid.
 * Sort, filter and page are URL-owned (non-negotiable #9); the grid is
 * server-driven through `useSubscriptions`.
 */
export function SubscriptionsView() {
  // `/` focuses this view's filter (ADR-0109).
  const filterRef = useRef<HTMLInputElement>(null);
  useFilterShortcut(filterRef);
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as SubscriptionsSearch;
  const navigate = useNavigate();
  const setSearch = (next: Partial<SubscriptionsSearch>, replace = false) =>
    void navigate({ to: '.', replace, search: (prev: Record<string, unknown>) => ({ ...prev, ...next }) });
  const page = search.page ?? 1;
  const filter = useUrlFilter(search.q, (q) => setSearch({ q, page: undefined }));

  const sort = search.sort ?? DEFAULT_SORT;
  const params = { q: search.q, sort, page, size: PAGE_SIZE, marked: search.marked };
  const query = useSubscriptions(clusterId, params);

  // The open subscription is an address, not a copy: held as its id and looked up in the
  // rows each render, so a pause, an edit or a delete that refetches the listing is
  // reflected in the panel instead of leaving it showing the subscription as it was when
  // it was opened (non-negotiable #9).
  //
  // A shared or palette link can name a subscription that is not on the loaded page; it is looked up by
  // id then, rather than the link silently opening nothing.
  const onPage = (query.data?.data ?? []).find((q) => q.id === search.subscription);
  const offPage = useSubscription(clusterId, onPage ? undefined : search.subscription);
  const selected = onPage ?? offPage.subscription ?? null;
  // Neither the page nor an exact lookup has it: gone, or no longer visible to the caller. Not while still asking.
  const missing =
    !selected && search.subscription && !offPage.isPending && !offPage.isError ? search.subscription : undefined;
  useTitlePart('resource', selected?.name);
  const [createOpen, setCreateOpen] = useState(false);
  const { can, reach, createPatterns, loading: grantsLoading } = useCan();
  // Through a team or a share the caller may create under their patterns; only with neither is the control not theirs.
  const mayCreate =
    can('subscription:create', clusterId) || (createPatterns(clusterId, 'subscription')?.length ?? 0) > 0;

  // An empty grid has three quite different causes, and presenting an absence as
  // a fact is the one that misleads: a node Rahdar could not reach contributes no
  // rows, which looks exactly like a cluster with no subscriptions.
  const cluster = useCluster(clusterId);
  // Offered while grants load, and never hidden for want of a grant: an operator without it sees why (non-negotiable
  // #5). What the cluster cannot do is not offered at all (ADR-0258).
  const manageStatus = featureStatus(cluster.data?.features, FEATURE.subscriptionsManage, clusterId);
  const capabilityGate = featureGate(manageStatus, mayCreate, 'Create subscriptions and destinations', {
    loading: grantsLoading,
  });
  // A system with its own create form contributes it; the Artemis form is only for a system that does not. A
  // system none of whose subscription kinds can be created says so, instead of offering a form that cannot work.
  const createSlot = useClusterSlot('subscriptions.create', clusterId);
  const subscriptionKinds = (cluster.data?.kinds ?? []).filter((k) => k.resourceClass === 'SUBSCRIPTION');
  const system = cluster.data?.system?.id;
  const kafka = system === 'kafka';
  const groupOnTopic =
    subscriptionKinds.find((k) => k.id === 'kafka.group-topic') ??
    (subscriptionKinds.length === 1 ? subscriptionKinds[0] : undefined);
  // A Kafka kind cannot be created on this route, even when the driver lists the verb: the driver's create refuses,
  // and the Artemis form would write a queue. The control stays, disabled.
  const kafkaRefusal = kafkaSubscriptionRefusal(cluster.data?.system, groupOnTopic, 'create');
  const createRefusal =
    kafkaRefusal ??
    (cluster.data?.system && subscriptionKinds.length > 0 && !subscriptionKinds.some((k) => k.verbs.includes('create'))
      ? verbRefusal(cluster.data.system.name, subscriptionKinds[0].label, 'create')
      : undefined);
  const createGate = createRefusal ? null : capabilityGate;
  const createOpened = createOpen || (search.create !== undefined && createGate?.kind === 'allowed');
  const closeCreate = () => {
    setCreateOpen(false);
    if (search.create) setSearch({ create: undefined, createKind: undefined });
  };
  const one = kafka ? inSentence(groupOnTopic?.label.singular ?? 'Group on topic') : 'subscription';
  const many = kafka ? inSentence(groupOnTopic?.label.plural ?? 'Groups on topics') : 'subscriptions';
  const title = kafka ? (groupOnTopic?.label.plural ?? 'Groups on topics') : 'Subscriptions';
  const createLabel = kafka ? `New ${one}` : 'New subscription';
  const unreachable = (cluster.data?.topology.nodes ?? [])
    .flatMap((n) => n.endpoints)
    .filter((e) => e.lastError)
    .map((e) => e.name);

  const selectionSlot = useClusterSlot('subscriptions.selection', clusterId);

  // The third press on a header takes its sort away, which for the list's own order would change nothing: it turns round.
  const setSort = (next: string | undefined) =>
    setSearch({ sort: next ?? (sort === DEFAULT_SORT ? 'depth' : undefined), page: undefined });
  const setPage = (next: number) => setSearch({ page: next > 1 ? next : undefined });

  const [backlogOf, setBacklogOf] = useState<BacklogTarget | null>(null);
  // What the pane shows while its menu is open: a refresh that raises another row must not change what an item acts on.
  const [held, setHeld] = useState<SubscriptionView | null>(null);
  const lanes = useListedHealth(clusterId, params);
  const alone = useHealthOf(clusterId, selected && !onPage ? selected.id : undefined);
  const firing = useFiring(clusterId);
  // Rates and alerts decide the order of the rows and whether the pane is open, so the list waits for them, once.
  const drawn = useDrawnOnce(query.isLoading || lanes.isLoading || firing.isLoading);
  const listed = useMemo(() => query.data?.data ?? [], [query.data]);
  const known = useMemo(() => {
    const beside = [selected, held].filter((r) => r !== null && !listed.some((l) => l.id === r.id));
    return [...listed, ...(beside as SubscriptionView[])];
  }, [listed, selected, held]);
  const health = useMemo(
    () => new Map([...(alone.data?.data ?? []), ...(lanes.data?.data ?? [])].map((h) => [h.subscription, h])),
    [alone.data, lanes.data],
  );
  const alerts = firing.data?.data;
  // The page before stands in until its successor arrives, and says nothing of the rows of the new one.
  const asked = lanes.isError || (lanes.isSuccess && !lanes.isPlaceholderData);
  const book = useMemo<LaneBook>(
    () =>
      new Map(
        known.map((r) => [
          r.id,
          standingOf(r, health.get(r.id), { alerting: alertsOn(r, alerts ?? []).length > 0, asked }),
        ]),
      ),
    [known, health, alerts, asked],
  );
  // What the lanes and the marks of trouble are drawn from is missing, or part of it is: said, because a quiet list is
  // read as a healthy one.
  const unjudged = asked && !lanes.isError ? listed.filter((r) => !health.has(r.id)).length : 0;
  const unread = [
    lanes.isError && 'Rates could not be read',
    firing.isError && 'Alerts could not be read',
    unjudged > 0 && `No rates for ${formatNumber(unjudged)} of these`,
    firing.data?.hasNext && `Only the first ${formatNumber(firing.data.data.length)} alerts are shown`,
  ]
    .filter(Boolean)
    .join('. ');

  const troubled = (r: SubscriptionView) => (book.get(r.id)?.reading.tone ?? 'quiet') !== 'quiet';
  // Only the list's own order raises them: a sort the operator chose is the order the operator gets.
  const raised = sort === DEFAULT_SORT ? listed.filter(troubled) : [];
  const rows = raised.length > 0 ? [...raised, ...listed.filter((r) => !troubled(r))] : listed;
  const firstCalm = raised.length > 0 ? rows[raised.length]?.id : undefined;

  // The pane is closed unless something is chosen, or something is in trouble and the operator has not closed it.
  const stays = held && (listed.find((r) => r.id === held.id) ?? held);
  const offered = !search.subscription && search.pane === undefined ? (stays ?? raised.at(0)) : undefined;
  const shown = selected ?? offered;
  const standing = shown && book.get(shown.id);
  const failed = !selected && search.subscription && offPage.isError ? offPage.error : undefined;
  const closePane = () => {
    focusList(title);
    setSearch({ subscription: undefined, pane: 'closed' });
  };
  const beside = shown !== undefined || failed !== undefined;
  const columns = useMemo(
    () => laneColumns(book, system, (row) => setBacklogOf({ clusterId, id: row.id, name: row.name }), beside),
    [book, clusterId, system, beside],
  );
  const total = query.data?.count ?? 0;
  const gaps = query.data?.gaps ?? [];

  const {
    allMatching,
    setAllMatching,
    clearSelection,
    toggleRow,
    toggleAll,
    selectedKeys,
    count,
    pageAllPicked,
    matching,
    selection,
  } = useSubscriptionSelection(rows, total, search.q, search.marked);

  if (!drawn) {
    return (
      <Page fill>
        <PageHeader title={title} />
        <LoadingState label={`Loading ${many}`} blockSize="24rem" />
      </Page>
    );
  }
  return (
    <Page fill>
      <PageHeader title={title} />
      <ClusterListGaps clusterId={clusterId} gaps={gaps} empty={query.isSuccess && rows.length === 0 && !search.q} />
      <Split
        detailLabel="The open subscription"
        offered={offered !== undefined}
        onClose={closePane}
        detail={
          failed ? (
            <ErrorState error={failed} />
          ) : shown && standing ? (
            <SubscriptionPane
              key={shown.id}
              clusterId={clusterId}
              subscription={shown}
              health={health.get(shown.id)}
              standing={standing}
              alerts={alertsOn(shown, alerts ?? [])}
              members={kafka}
              onHold={(on) => setHeld(on ? shown : null)}
              onMore={() => setSearch({ subscription: shown.id, pane: 'details' })}
              onClose={closePane}
            />
          ) : null
        }
        list={
          <DataTable
            label={title}
            openKey={shown && rowKey(shown)}
            divider={(r) =>
              r.id === firstCalm
                ? // Another page may hold more that are in trouble, so the others are counted only when all are here.
                  total > listed.length
                  ? 'Most waiting first'
                  : `${formatNumber(total - raised.length)} others, most waiting first`
                : undefined
            }
            storageKey="subscriptions"
            height="fill"
            columns={columns}
            data={rows}
            loading={query.isPending}
            error={query.isError ? <ErrorState error={query.error} onRetry={() => void query.refetch()} /> : undefined}
            sort={sort}
            onSortChange={setSort}
            onRowClick={(r) => setSearch({ subscription: r.id, pane: undefined })}
            onFollow={(r) => setSearch({ subscription: r.id, pane: undefined }, true)}
            rowKey={rowKey}
            paged={total > listed.length}
            selectable
            selected={selectedKeys}
            onToggleRow={toggleRow}
            onToggleAll={toggleAll}
            toolbar={{
              // One bar in one place: the filter, or, once rows are picked, what can be done to them.
              start:
                count > 0 ? (
                  <SelectionBar
                    count={count}
                    total={total}
                    matching={matching}
                    allMatching={allMatching}
                    // "All matching" is sent as the text of the filter, which does not say that only marked ones are meant.
                    canSelectAll={!allMatching && !search.marked && pageAllPicked && total > rows.length}
                    onSelectAll={() => setAllMatching(true)}
                    onClear={clearSelection}
                    one={one}
                    many={many}
                  >
                    {selectionSlot.map(({ id, Component }) => (
                      <Component
                        key={id}
                        clusterId={clusterId}
                        selection={selection}
                        count={count}
                        clear={clearSelection}
                      />
                    ))}
                  </SelectionBar>
                ) : (
                  <div className={barClasses.bar} role="search">
                    <TextInput
                      ref={filterRef}
                      aria-label={`Filter ${many}`}
                      placeholder={query.data ? `Filter ${formatNumber(total)} ${many}` : `Filter ${many}`}
                      value={filter.text}
                      onChange={(e) => filter.type(e.currentTarget.value)}
                      w="16rem"
                      size="xs"
                    />
                    {search.marked || listed.some((r) => r.quietMark) ? (
                      <Chip
                        size="xs"
                        variant="outline"
                        checked={search.marked ?? false}
                        onChange={(on) => setSearch({ marked: on || undefined, page: undefined })}
                      >
                        Marked
                      </Chip>
                    ) : null}
                  </div>
                ),
              // Not before the first page lands: a count while loading would claim there are none.
              end: (
                <>
                  {unread ? (
                    <Text size="xs" role="status">
                      {unread}
                    </Text>
                  ) : null}
                  {query.data && total > PAGE_SIZE ? (
                    <Pager page={page} pageSize={PAGE_SIZE} total={total} onChange={setPage} label={many} />
                  ) : query.data && (search.q || search.marked) ? (
                    <Text size="xs" c="dimmed" aria-live="polite">
                      {`${formatNumber(total)} found`}
                    </Text>
                  ) : null}
                </>
              ),
              primary:
                mayCreate && createGate ? (
                  <PermissionGate
                    verdict={createGate}
                    what={kafka ? 'creating a group on a topic' : 'creating a subscription'}
                  >
                    <Button size="xs" disabled={createGate.kind === 'blocked'} onClick={() => setCreateOpen(true)}>
                      {createLabel}
                    </Button>
                  </PermissionGate>
                ) : createRefusal || createGate === null ? undefined : (
                  <RequestButton clusterId={clusterId} type="subscription" noun="subscription" />
                ),
            }}
            rowMenu={{
              label: (r) => r.name,
              render: (r, menu) => (
                <ResourceActions
                  kind="subscription"
                  clusterId={clusterId}
                  target={{ id: r.id, kind: r.kind, name: r.name, destination: r.destination, snapshot: r }}
                  restoreFocus={menu.restoreFocus}
                />
              ),
            }}
            empty={
              <SubscriptionsEmpty
                clusterId={clusterId}
                gaps={gaps}
                filterText={search.q ?? ''}
                marked={search.marked ?? false}
                unreachable={unreachable}
                reach={reach('subscription:read', clusterId)}
                createGate={mayCreate ? createGate : null}
                one={one}
                many={many}
                kafka={kafka}
                onClearFilter={() => {
                  if (search.marked) setSearch({ marked: undefined, page: undefined });
                  if (search.q) filter.clear();
                }}
                onCreate={() => setCreateOpen(true)}
              />
            }
          />
        }
      />

      <SubscriptionDetailDrawer
        subscription={search.pane === 'details' ? selected : null}
        missing={missing}
        onClose={() => setSearch(missing ? { subscription: undefined, pane: undefined } : { pane: undefined })}
      />
      <BacklogDrawer target={backlogOf} onClose={() => setBacklogOf(null)} />
      {kafka ? null : createSlot.length > 0 ? (
        createSlot.map(({ id, Component }) => (
          <Component
            key={`${id}:${search.create ?? ''}`}
            clusterId={clusterId}
            opened={createOpened}
            onClose={closeCreate}
            name={search.create}
            kind={search.createKind}
          />
        ))
      ) : (
        <CreateSubscriptionForm
          key={search.create ?? ''}
          clusterId={clusterId}
          opened={createOpened}
          onClose={closeCreate}
          name={search.create}
        />
      )}
    </Page>
  );
}
