import { useCallback, useEffect, useId, useMemo, useRef, useState, type ReactNode } from 'react';
import { Button, Drawer, Kbd, Menu } from '@mantine/core';
import { useDebouncedValue, useMediaQuery } from '@mantine/hooks';
import { useQueryClient } from '@tanstack/react-query';
import { IconBookmarks, IconDownload, IconPencil } from '@tabler/icons-react';

import { ApiError, request } from '../../kernel/api/request.ts';
import { resourceSearch } from '../../kernel/api/paging.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { useFilterShortcut } from '../../kernel/keyboard/filterShortcut.ts';
import { download } from '../../ui/download.ts';
import { followInApp } from '../../ui/inAppNavigation.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { FocusableScroll } from '../../ui/FocusableScroll.tsx';
import { ICON } from '../../ui/icons.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useShortcuts } from '../../ui/shortcuts.ts';
import { Notice } from '../../ui/Notice.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { NoClusters, RegisterCluster, useClusters, useEnvironments, type ClusterSummary } from '../clusters/index.ts';

import {
  keys,
  useSearchCatalogue,
  useSearchPlan,
  type SavedSearch,
  type SearchClusterEvent,
  type SearchClusterRef,
  type SearchFix,
  type SearchPlan,
  type SearchRow,
  type SearchSystem,
} from './api.ts';
import { ActionLine } from './ActionLine.tsx';
import { useAddedColumns } from './addedColumns.ts';
import { ChartTab } from './ChartTab.tsx';
import { ClusterStrip, stateWords } from './ClusterStrip.tsx';
import { clearLegacyHistory } from './useQueryHistory.ts';
import type { CompletionData } from './completion.ts';
import { toCsv, toJson } from './exportRows.ts';
import { HistogramBand } from './HistogramBand.tsx';
import { Inspector, type ValueAction } from './Inspector.tsx';
import { clusterRefs } from './planClusters.ts';
import { OutcomeTab } from './OutcomeTab.tsx';
import { PlanTab } from './PlanTab.tsx';
import { QueriesDrawer } from './QueriesDrawer.tsx';
import { QueryEditor, type QueryEditorHandle } from './QueryEditor.tsx';
import { applyEdits, quoteIdentifier } from './queryEdits.ts';
import { ResultGrid } from './ResultGrid.tsx';
import { ResultTabs, type ResultTab } from './ResultTabs.tsx';
import { SavePopover } from './SavePopover.tsx';
import { ScopeBar } from './ScopeBar.tsx';
import { EMPTY_QUERY, writeAppend, writeGroupBy } from './scopeWrite.ts';
import { formatSearchFragment, useSearchFragment } from './searchFragment.ts';
import { seconds, StatusLine } from './StatusLine.tsx';
import { searchRowKey, useSqlStream } from './useSqlStream.ts';
import { useKeysWithin } from './useKeysWithin.ts';
import classes from './SearchView.module.css';
import { formatNumber } from '../../ui/number.ts';

const EXPORT: ActionVerb = { verb: 'Export', past: 'Exported', progressive: 'Exporting' };

/** Settled states of a cluster that did not read anything. */
const UNREAD = new Set(['FAILED', 'NOT_SEARCHED', 'NOT_SUPPORTED']);

/** A cluster the search could not look at, as opposed to one whose FROM matched nothing, which the empty state names. */
const unread = (c: { state: string; reason: string | null }) =>
  UNREAD.has(c.state) && c.reason !== 'UNMATCHED' && c.reason !== 'NO_COLUMN';

const MESSAGE_READ = 'message:read';

/**
 * Why no cluster was searched, in words: each cluster's own cause, or when the search never reached a cluster (every one
 * refused it at planning), the plan's refusals and the clusters the caller may not read.
 */
function noClusterCauses(
  clusters: readonly SearchClusterEvent[],
  plan: SearchPlan | null | undefined,
  names: ReadonlyMap<string, string>,
): string {
  const sentences = clusters.map(
    (c) => `${names.get(c.clusterId) ?? c.clusterId}: ${(c.cause?.message ?? stateWords(c)).replace(/\.$/, '')}.`,
  );
  if (sentences.length === 0 && plan) {
    for (const mark of plan.marks) {
      if (mark.severity === 'error' && mark.message) sentences.push(mark.message);
    }
    for (const c of plan.scope.notReadable ?? []) {
      sentences.push(`${c.name}: you cannot read messages on this cluster.`);
    }
  }
  return sentences.length > 0 ? sentences.join(' ') : 'No cluster in scope could be read.';
}

function refOf(cluster: ClusterSummary, environments: ReadonlyMap<string, string>): SearchClusterRef {
  return {
    id: cluster.id,
    name: cluster.name,
    system: cluster.system.id as SearchSystem,
    environment: cluster.environmentId ? (environments.get(cluster.environmentId) ?? null) : null,
  };
}

/** The text after FROM in a query, for the field samples. */
function sourceOf(query: string, from: { from: number; to: number } | undefined): string {
  return from
    ? query
        .slice(from.from, from.to)
        .replace(/^\s*from\s+/i, '')
        .trim()
    : '*';
}

/**
 * Message search (ADR-0274): one query over every cluster the viewer can read. The page reads as three zones: what I am
 * asking (scope, editor, cost), what came back (strip, status, tabs) and this one message (the inspector). The fragment of
 * the address holds the query, so a link carries it without sending its text anywhere.
 */
export function SearchView() {
  const clusters = useClusters();
  const environments = useEnvironments();
  const { can, loading: grantsLoading } = useCan();
  useEffect(clearLegacyHistory, []);

  const envNames = useMemo(
    () => new Map((environments.data ?? []).map((e) => [e.id, e.name] as const)),
    [environments.data],
  );
  const all = useMemo(() => (clusters.data ?? []).map((c) => refOf(c, envNames)), [clusters.data, envNames]);
  const readable = (clusters.data ?? []).filter((c) => can(MESSAGE_READ, c.id));

  let body: ReactNode;
  let workspace = false;
  if (clusters.isPending || (grantsLoading && clusters.data === undefined)) {
    body = <LoadingState label="Loading Message search" blockSize="14rem" />;
  } else if (clusters.isError) {
    body = <ErrorState error={clusters.error} onRetry={() => void clusters.refetch()} />;
  } else if (clusters.data.length === 0) {
    body = <NoClusters action={<RegisterCluster />} />;
  } else if (!grantsLoading && readable.length === 0) {
    // The viewer reads no cluster: there is nothing to search, so there is no editor to leave out of reach.
    body = (
      <EmptyState
        kind="empty"
        title="You cannot read messages on any cluster"
        description={
          <>
            Searching needs the permission to read messages on at least one cluster, and your account has it on none of
            the {clusters.data.length} {clusters.data.length === 1 ? 'cluster' : 'clusters'} here. An administrator
            grants it in{' '}
            <a
              href="/admin?tab=teams"
              className={linkClasses.link}
              style={{ whiteSpace: 'nowrap' }}
              onClick={(e) => followInApp(e, '/admin?tab=teams')}
            >
              Administration → Teams
            </a>
            .
          </>
        }
      />
    );
  } else {
    workspace = true;
    body = (
      <Workspace
        all={all}
        readable={new Set(readable.map((c) => c.id))}
        systems={new Map(readable.map((c) => [c.id, c.system.id as SearchSystem] as const))}
      />
    );
  }
  return (
    <Page fill>
      {workspace ? null : <PageHeader title="Message search" />}
      {body}
    </Page>
  );
}

function Workspace({
  all,
  readable,
  systems,
}: Readonly<{
  all: readonly SearchClusterRef[];
  readable: ReadonlySet<string>;
  systems: ReadonlyMap<string, SearchSystem>;
}>) {
  const qc = useQueryClient();
  const costId = useId();
  const fragment = useSearchFragment();
  const stream = useSqlStream();
  const catalogue = useSearchCatalogue();
  const editor = useRef<QueryEditorHandle>(null);

  const [query, setQuery] = useState(fragment.initial.q);
  const [loaded, setLoaded] = useState<SavedSearch | null>(null);
  const [opened, setOpened] = useState(fragment.initial.q !== '');
  const [folded, setFolded] = useState(false);
  const [filter, setFilter] = useState<string | null>(null);
  const [tab, setTab] = useState<ResultTab | undefined>(undefined);
  const [openKey, setOpenKey] = useState<string | null>(null);
  const [added, addColumn] = useAddedColumns();
  const [queriesOpen, setQueriesOpen] = useState(false);
  const [saveOpen, setSaveOpen] = useState(false);
  const [instant, setInstant] = useState(false);
  const narrow = useMediaQuery('(max-width: 64rem)');
  // How the inspector was opened decides whether it moves in: a key press never animates.
  const how = useRef<'pointer' | 'keyboard'>('pointer');
  const body = useRef<HTMLDivElement>(null);
  // The last input decides it, wherever on the page it lands, so the listeners are on the document and not on the body.
  useEffect(() => {
    const key = () => {
      how.current = 'keyboard';
    };
    const pointer = () => {
      how.current = 'pointer';
    };
    document.addEventListener('keydown', key, true);
    document.addEventListener('pointerdown', pointer, true);
    return () => {
      document.removeEventListener('keydown', key, true);
      document.removeEventListener('pointerdown', pointer, true);
    };
  }, []);

  const refs = useMemo(() => new Map(all.map((c) => [c.id, c] as const)), [all]);
  const names = useMemo(() => new Map(all.map((c) => [c.id, c.name] as const)), [all]);

  const blank = query.trim() === '';
  const [debounced] = useDebouncedValue(blank ? EMPTY_QUERY : query, 300);
  const planQuery = useSearchPlan(blank ? EMPTY_QUERY : debounced);
  const plan = planQuery.data;
  // The clusters a plan names, which include any the list does not hold; the visible list wins.
  const outcomeRefs = useMemo(
    () => new Map([...clusterRefs(stream.plan ?? plan ?? null), ...refs]),
    [stream.plan, plan, refs],
  );
  const current = !blank && debounced === query;
  const blocked = blank || (current && plan !== undefined && plan.verdict !== 'OK');

  const edit = useCallback(
    (next: string) => {
      setQuery(next);
      setOpened(false);
      fragment.schedule({ q: next });
    },
    [fragment],
  );

  const status = stream.status;
  const running = status === 'starting' || status === 'running' || status === 'tailing';
  const hasResult = status !== 'idle';

  const execute = (mode: 'RUN' | 'TAIL') => {
    if (blocked || running) return;
    fragment.flush({ q: query, live: mode === 'TAIL' });
    const unchanged = loaded !== null && loaded.query === query;
    stream.start(unchanged ? { savedId: loaded.id } : { query }, mode);
    setOpened(false);
    setFolded(true);
    setFilter(null);
    setOpenKey(null);
    setTab(undefined);
  };
  const stop = () => {
    if (running) stream.stop();
  };

  // The server records a search when it ends, so the history is read afresh then.
  useEffect(() => {
    if (['complete', 'partial', 'stopped', 'failed'].includes(status)) {
      void qc.invalidateQueries({ queryKey: keys.searchHistory });
    }
  }, [status, qc]);

  const unfold = useCallback(() => {
    setFolded(false);
    requestAnimationFrame(() => editor.current?.focusEnd());
  }, []);

  // `/` focuses the query, as it focuses a filter on other pages.
  const proxy = useRef({
    isConnected: true,
    focus: () => unfold(),
    select: () => undefined,
  });
  useFilterShortcut(proxy as unknown as React.RefObject<HTMLInputElement>);

  const openQueries = (byKey: boolean) => {
    setInstant(byKey);
    setQueriesOpen(true);
  };
  useShortcuts({
    title: 'Message search',
    order: 10,
    shortcuts: [
      { what: 'Expand the editor and focus it', keys: [['e']], run: unfold, palette: true },
      { what: 'Open the Queries drawer', keys: [['o']], run: () => openQueries(true), palette: true },
      { what: 'Run', keys: [['mod', 'Enter']], run: () => execute('RUN'), palette: true },
      { what: 'Tail', keys: [['mod', 'Shift', 'Enter']], run: () => execute('TAIL'), palette: true },
      { what: 'Stop, keeping the rows', keys: [['mod', '.']], run: stop, palette: true },
      { what: 'Next or previous message', keys: [['j'], ['k']] },
      { what: 'Complete a name', keys: [['Ctrl', 'Space']] },
      { what: 'Go to the next problem', keys: [['F8']] },
      { what: 'Close completion, then the inspector, then the editor', keys: [['Escape']] },
    ],
  });

  const rows = stream.rows;
  const shown = useMemo(() => (filter ? rows.filter((r) => r.clusterId === filter) : rows), [rows, filter]);
  const openRow = openKey ? (shown.find((r) => searchRowKey(r) === openKey) ?? null) : null;
  const step = (delta: 1 | -1) => {
    const at = shown.findIndex((r) => searchRowKey(r) === openKey);
    const next = shown[at + delta];
    if (next) {
      how.current = 'keyboard';
      setOpenKey(searchRowKey(next));
    }
  };
  // With the inspector open, its keys work from the grid too, where focus stays after a keyboard open.
  useKeysWithin(body, (e) => {
    const target = e.target as HTMLElement;
    if (!openKey || e.defaultPrevented || e.ctrlKey || e.metaKey || e.altKey) return;
    if (target.closest('.cm-editor, input, textarea, [role="menu"], [role="dialog"]')) return;
    if (e.key === 'Escape') setOpenKey(null);
    else if (target.closest('[role="grid"]') && (e.key === 'j' || e.key === 'k')) {
      // Steps from the open message, not from the focused row, which `j` moves in any other list.
      e.preventDefault();
      step(e.key === 'j' ? 1 : -1);
    }
  });

  const catalogueNames = useMemo(() => (catalogue.data?.columns ?? []).map((c) => c.name), [catalogue.data]);
  const onValue = (action: ValueAction) => {
    if (!plan) return;
    const field = /^(props|headers)\./.test(action.field)
      ? action.field
      : quoteIdentifier(action.field, catalogueNames);
    const next =
      action.kind === 'groupBy'
        ? writeGroupBy(query, plan, field)
        : writeAppend(query, plan, `${field} ${action.kind === 'only' ? '=' : '<>'} ${action.literal}`);
    if (next === null) {
      notify.failed({
        action: { verb: 'Edit', past: 'Edited', progressive: 'Editing' },
        subject: 'the query',
        cause: 'The query has an error, so Rahdar cannot tell where to add the condition.',
        next: 'Fix the error, then try again.',
      });
      return;
    }
    edit(next);
    unfold();
  };

  const completion = useMemo<CompletionData>(
    () => ({
      catalogue: catalogue.data,
      clusters: all.map((cluster) => ({ cluster, readable: readable.has(cluster.id) })),
      subscriptions: async (clusterIds) => {
        const lists = await Promise.all(
          clusterIds.map((id) =>
            qc.fetchQuery({
              queryKey: ['sql', 'completion', id],
              staleTime: 30_000,
              queryFn: async () => {
                const kafka = systems.get(id) === 'kafka';
                const path = kafka ? 'destinations' : 'subscriptions';
                const page = await request<{ data: { name: string; kind?: string }[] }>(
                  `/clusters/${id}/${path}${resourceSearch({ size: 500 })}`,
                );
                return page.data
                  .filter((s) => systems.get(id) !== 'rabbitmq' || s.kind === 'rabbitmq.stream')
                  .map((s) => s.name);
              },
            }),
          ),
        );
        return lists.flat();
      },
      fields: (body) => request('/sql/fields', { method: 'POST', body: JSON.stringify(body) }),
      scope: () => (plan?.scope.kind === 'LIST' ? plan.scope.searched.map((c) => c.id) : null),
      source: () => sourceOf(query, plan?.clauses?.from),
    }),
    [catalogue.data, all, readable, systems, qc, plan, query],
  );

  const link = () => {
    const url = new URL('/search', globalThis.location.origin);
    url.hash = formatSearchFragment({ q: query });
    return url.toString();
  };
  const fix = (f: SearchFix) => edit(applyEdits(query, f.edits));

  const examples = (catalogue.data?.examples ?? []).slice(0, 4);
  const searchable = useMemo(() => new Set(systems.values()), [systems]);
  const failedIds = stream.clusters.filter((c) => c.state === 'FAILED' && c.retryable).map((c) => c.clusterId);
  const resultSystems = useMemo(
    () => new Set(stream.clusters.map((c) => refs.get(c.clusterId)?.system).filter((s): s is SearchSystem => !!s)),
    [stream.clusters, refs],
  );
  const estimates = useMemo(
    () => new Map((stream.plan ?? plan)?.clusters.map((c) => [c.cluster.id, c.estimate.messages] as const) ?? []),
    [stream.plan, plan],
  );

  const exportRows = (format: 'csv' | 'json') => {
    const text = format === 'csv' ? toCsv(shown) : toJson(shown);
    download(
      `message-search.${format}`,
      text,
      format === 'csv' ? 'text/csv;charset=utf-8' : 'application/json;charset=utf-8',
    );
    notify.succeeded({
      action: EXPORT,
      subject: `${formatNumber(shown.length)} rows in view as ${format.toUpperCase()}. Only the rows on screen are in the file`,
    });
  };

  const clearFilter = () => setFilter(null);
  const filterName = filter ? (names.get(filter) ?? filter) : null;

  const emptyResult = () => {
    if (filter && rows.length > 0) {
      const asked = stream.clusters.find((c) => c.clusterId === filter);
      if (asked && (asked.state === 'NOT_SEARCHED' || asked.state === 'FAILED' || asked.state === 'NOT_SUPPORTED')) {
        // The filtered cluster was asked and holds no subscription by that name: say so in the Outcome's words.
        if (asked.reason === 'UNMATCHED') {
          return (
            <EmptyState
              kind="empty"
              title={`No subscription on ${filterName} matches ${sourceOf(query, stream.plan?.clauses?.from ?? plan?.clauses?.from)}`}
              description="The query ran on this cluster and found no subscription by that name. The cause is in the Outcome tab."
              action={
                <>
                  <Button variant="default" size="sm" onClick={() => setTab('outcome')}>
                    See Outcome
                  </Button>
                  <Button variant="default" size="sm" onClick={clearFilter}>
                    Show every cluster
                  </Button>
                </>
              }
            />
          );
        }
        // The filtered cluster was never read: not "searched, nothing found".
        return (
          <EmptyState
            kind="empty"
            title={`${filterName} was not searched`}
            description={`${asked.cause?.message ?? stateWords(asked)} The cause is in the Outcome tab.`}
            action={
              <>
                <Button variant="default" size="sm" onClick={() => setTab('outcome')}>
                  See Outcome
                </Button>
                <Button variant="default" size="sm" onClick={clearFilter}>
                  Show every cluster
                </Button>
              </>
            }
          />
        );
      }
      return (
        <EmptyState
          kind="filtered"
          title={`No rows from ${filterName} in this result`}
          onClearFilters={clearFilter}
          action={undefined}
          description="Other clusters returned rows. Clear the view filter to see them."
        />
      );
    }
    if (running) return null;
    const unreadable = stream.clusters.length === 0 || stream.clusters.every(unread);
    if (status !== 'failed' && unreadable && (stream.done || status === 'disconnected')) {
      return (
        <EmptyState
          kind="empty"
          title="No cluster could be searched"
          description={
            stream.clusters.length === 1 && stream.clusters[0]?.cause
              ? `${names.get(stream.clusters[0].clusterId) ?? stream.clusters[0].clusterId}: ${stream.clusters[0].cause.message}`
              : `Every cluster was left out or failed. ${noClusterCauses(stream.clusters, stream.plan, names)} Each cause is in the Outcome tab.`
          }
          action={
            <Button variant="default" size="sm" onClick={() => setTab('outcome')}>
              See Outcome
            </Button>
          }
        />
      );
    }
    if (stream.plan?.marks.some((m) => m.code === 'NO_SUBSCRIPTION_MATCHED')) {
      const from = sourceOf(query, stream.plan.clauses?.from);
      return (
        <EmptyState
          kind="empty"
          title={`No subscription matches ${from} in the searched clusters`}
          description="Check the name, or see Examples for each system's wildcards."
        />
      );
    }
    const examined = stream.progress?.examined ?? 0;
    if (
      stream.clusters.length > 0 &&
      stream.clusters.every((c) => c.state === 'NOT_SEARCHED' && c.reason === 'UNMATCHED')
    ) {
      // Every cluster answered that FROM names nothing it has: say so, with its words, instead of a read that found no rows.
      return (
        <EmptyState
          kind="empty"
          title={`Nothing matches ${sourceOf(query, stream.plan?.clauses?.from ?? plan?.clauses?.from)} on the searched clusters`}
          description={`${stream.clusters[0]?.cause?.message ?? ''} Check the name, or see Examples for each system's wildcards.`.trim()}
          action={
            <Button variant="default" size="sm" onClick={unfold}>
              Edit query
            </Button>
          }
        />
      );
    }
    const skipped = stream.clusters.filter((c) => c.state === 'NOT_SEARCHED' && c.reason === 'UNREADABLE');
    const read = stream.clusters.filter((c) => !(c.state === 'NOT_SEARCHED' && c.reason !== 'PERMISSION')).length;
    const skippedNote =
      skipped.length > 0
        ? ` ${skipped.map((c) => names.get(c.clusterId) ?? c.clusterId).join(', ')} could not be read at all, so nothing there was searched.`
        : '';
    // Nothing examined is not "searched and found nothing": say whether the source was empty or never read.
    const cause =
      examined === 0
        ? `No message was read from ${read} cluster${read === 1 ? '' : 's'}. What the query names may hold nothing in this window, or the broker returned nothing to read.`
        : `Searched ${formatNumber(examined)} messages in ${read} cluster${read === 1 ? '' : 's'}. Widen the time window or remove a filter.`;
    return (
      <EmptyState
        kind="empty"
        title="No messages matched"
        description={cause + skippedNote}
        action={
          <Button variant="default" size="sm" onClick={unfold}>
            Edit query
          </Button>
        }
      />
    );
  };

  const inspector = openRow ? (
    <Inspector
      key={searchRowKey(openRow)}
      row={openRow}
      onClose={() => setOpenKey(null)}
      onStep={step}
      onAction={onValue}
      onAddColumn={addColumn}
    />
  ) : null;

  const lead = folded ? (
    <div className={classes.folded}>
      <Button
        variant="default"
        size="sm"
        leftSection={<IconPencil size={ICON.sm} aria-hidden="true" />}
        rightSection={
          <Kbd size="xs" aria-hidden="true">
            e
          </Kbd>
        }
        onClick={unfold}
      >
        Edit
      </Button>
      <code className={classes.echo} title={query}>
        {query.replaceAll(/\s+/g, ' ')}
      </code>
    </div>
  ) : undefined;

  const resultsZone = () => {
    if (status === 'idle') {
      return (
        <div className={classes.idle}>
          {opened ? (
            <Notice tone="info" title="Opened from a link">
              Review it, then press Run.
              {plan?.time.kind === 'RELATIVE' ? ' The time window is relative to now.' : ''}
              {plan && plan.scope.hiddenNamed + plan.scope.notReadable.length > 0
                ? plan.scope.hiddenNamed + plan.scope.notReadable.length === 1
                  ? ' A cluster in this link is unavailable to you.'
                  : ` ${plan.scope.hiddenNamed + plan.scope.notReadable.length} clusters in this link are unavailable to you.`
                : ''}
            </Notice>
          ) : null}
          <EmptyState
            kind="empty"
            title="Search messages across your clusters"
            description="Write SQL, or start from an example. Nothing runs until you press Run."
            action={
              <div className={classes.examples}>
                {examples.map((e) => (
                  <Button
                    key={e.title}
                    variant="default"
                    size="sm"
                    onClick={() => {
                      setLoaded(null);
                      edit(e.query);
                      unfold();
                    }}
                  >
                    {e.title}
                  </Button>
                ))}
              </div>
            }
          />
        </div>
      );
    }
    if (status === 'failed' && stream.error) {
      return (
        <ErrorState
          error={stream.error}
          onRetry={() => execute(stream.mode)}
          next={undefined}
          actions={
            <Button variant="default" size="sm" onClick={unfold}>
              Edit query
            </Button>
          }
        />
      );
    }
    const tail = status === 'tailing' || stream.mode === 'TAIL';
    const count = (stream.plan ?? plan)?.statement === 'COUNT';
    const sampleOf = stream.progress?.matched ?? 0;
    const sampled = !count && !filter && (status === 'tailing' || status === 'stopped') && sampleOf > rows.length;
    return (
      <div className={classes.results}>
        <ClusterStrip
          clusters={stream.clusters}
          names={names}
          estimates={estimates}
          filter={filter}
          onFilter={setFilter}
          onRetry={(id) => stream.retry([id])}
        />
        <StatusLine
          status={status}
          clusters={stream.clusters}
          progress={stream.progress}
          done={stream.done}
          tail={stream.tail}
          shown={shown.length}
          loaded={count ? null : shown.length}
          loadStep={(stream.plan ?? plan)?.budget.maxRows ?? 0}
          captured={tail && stream.clusters.some((c) => c.source !== 'BROKER')}
          waiting={stream.waiting.length}
          filterName={filterName}
          onClearFilter={clearFilter}
          onRetryFailed={() => stream.retry(failedIds)}
          onLoadMore={stream.loadMore}
          onDetails={() => setTab('outcome')}
        />
        {status === 'disconnected' ? (
          <ErrorState
            variant="inline"
            error={new ApiError(0, {})}
            next={`The connection to the search was lost after ${seconds(stream.progress?.elapsedMs ?? 0)}. The rows so far are kept.`}
            actions={
              <Button variant="default" size="xs" onClick={() => execute(stream.mode)}>
                Run again
              </Button>
            }
          />
        ) : null}
        <div className={classes.zone} data-inspector={inspector ? 'open' : undefined}>
          <div className={classes.main}>
            <ResultTabs
              count={count}
              matched={shown.length}
              total={rows.length}
              clusters={stream.clusters}
              value={tab}
              onChange={setTab}
              messages={
                <>
                  <HistogramBand
                    histogram={stream.histogram}
                    names={names}
                    query={query}
                    plan={stream.plan ?? plan ?? null}
                    untimed={shown.filter((r) => !r.timestamp).length}
                    onlyCluster={filter}
                    caption={
                      sampled
                        ? `Bars count all ${formatNumber(sampleOf)} matched. The grid shows ${formatNumber(rows.length)}.`
                        : null
                    }
                    onQueryChange={edit}
                  />
                  <ResultGrid
                    rows={shown}
                    queryOrdered={(stream.plan ?? plan)?.clauses?.orderBy != null}
                    systems={resultSystems}
                    added={added}
                    openKey={openKey}
                    newCount={stream.waiting.length}
                    live={running}
                    loading={(status === 'starting' || status === 'running') && rows.length === 0}
                    empty={emptyResult()}
                    onOpen={(row: SearchRow) => {
                      stream.freeze();
                      setOpenKey(searchRowKey(row));
                    }}
                    onAtTopChange={(atTop) => {
                      if (!atTop) stream.freeze();
                    }}
                    onShowNew={stream.showNew}
                  />
                </>
              }
              chart={<ChartTab groups={stream.groups} partial={status === 'partial' || status === 'stopped'} />}
              outcome={
                <OutcomeTab
                  clusters={stream.clusters}
                  refs={outcomeRefs}
                  rows={stream.rows}
                  tail={stream.tail}
                  tailing={status === 'tailing'}
                  onRetry={(id) => stream.retry([id])}
                />
              }
              plan={<PlanTab plan={stream.plan ?? plan ?? null} />}
            />
          </div>
          {inspector && !narrow ? (
            <div className={classes.inspector} data-motion={how.current === 'keyboard' ? 'none' : 'enter'}>
              {inspector}
            </div>
          ) : null}
        </div>
        {inspector && narrow ? (
          <Drawer
            opened
            onClose={() => setOpenKey(null)}
            position="right"
            size="26rem"
            scrollAreaComponent={FocusableScroll}
            withCloseButton={false}
            aria-label="Message"
          >
            {inspector}
          </Drawer>
        ) : null}
      </div>
    );
  };

  return (
    <>
      <PageHeader
        title="Message search"
        actions={
          <>
            {shown.length > 0 ? (
              <Menu position="bottom-end" withinPortal>
                <Menu.Target>
                  <Button variant="default" size="sm" leftSection={<IconDownload size={ICON.sm} aria-hidden="true" />}>
                    Export
                  </Button>
                </Menu.Target>
                <Menu.Dropdown>
                  <Menu.Label>{`The ${formatNumber(shown.length)} rows in view`}</Menu.Label>
                  <Menu.Item onClick={() => exportRows('csv')}>CSV</Menu.Item>
                  <Menu.Item onClick={() => exportRows('json')}>JSON</Menu.Item>
                </Menu.Dropdown>
              </Menu>
            ) : null}
            <Button
              variant="default"
              size="sm"
              leftSection={<IconBookmarks size={ICON.sm} aria-hidden="true" />}
              rightSection={
                <Kbd size="xs" aria-hidden="true">
                  o
                </Kbd>
              }
              onClick={() => openQueries(false)}
            >
              Queries
            </Button>
          </>
        }
      />
      <div className={classes.body} ref={body}>
        <ScopeBar
          plan={plan}
          query={query}
          clusters={all}
          onQueryChange={(next) => {
            setLoaded(null);
            edit(next);
          }}
          onShowInQuery={() => {
            setFolded(false);
            requestAnimationFrame(() => {
              const range = plan?.scope.clause;
              if (range) editor.current?.select(range.from, range.to);
              editor.current?.focus();
            });
          }}
        />
        <div className={classes.editor} data-folded={folded || undefined}>
          <QueryEditor
            ref={editor}
            value={query}
            onChange={(next) => edit(next)}
            onRun={() => execute('RUN')}
            onTail={() => execute('TAIL')}
            onStop={stop}
            onEscape={() => {
              if (!hasResult) return;
              setFolded(true);
              requestAnimationFrame(() =>
                document.querySelector<HTMLElement>('[role="grid"]')?.focus({ preventScroll: true }),
              );
            }}
            completion={completion}
            marks={current ? plan?.marks : undefined}
            marksFor={debounced}
            folded={folded}
            describedBy={costId}
          />
        </div>
        <ActionLine
          id={costId}
          lead={lead}
          plan={blank ? undefined : plan}
          query={query}
          planning={planQuery.isFetching && !current}
          running={running}
          link={link}
          onRun={() => execute('RUN')}
          onTail={() => execute('TAIL')}
          onStop={stop}
          onSave={() => setSaveOpen((o) => !o)}
          saveWrap={(button) => (
            <SavePopover
              key={loaded?.id ?? 'new'}
              query={query}
              loaded={loaded?.mine ? loaded : null}
              opened={saveOpen}
              onOpenChange={setSaveOpen}
              onSaved={setLoaded}
            >
              {button}
            </SavePopover>
          )}
          onFix={fix}
        />
        {resultsZone()}
      </div>
      <QueriesDrawer
        opened={queriesOpen}
        onClose={() => setQueriesOpen(false)}
        onLoad={(text, saved) => {
          setLoaded(saved);
          edit(text);
          unfold();
        }}
        onDeleted={(id) => setLoaded((held) => (held?.id === id ? null : held))}
        systems={searchable}
        instant={instant}
      />
    </>
  );
}
