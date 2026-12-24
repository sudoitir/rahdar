import { useMemo, useState } from 'react';
import { ActionIcon, Button, Drawer, Menu, Tabs, Text, TextInput } from '@mantine/core';
import { IconDots, IconTrash } from '@tabler/icons-react';

import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { FocusableScroll } from '../../ui/FocusableScroll.tsx';
import { ICON } from '../../ui/icons.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { Column } from '../../ui/table/columns.ts';

import {
  useDeleteSavedSearch,
  useDeleteSearchHistory,
  useSavedSearches,
  useSaveSearch,
  useSearchCatalogue,
  type SavedSearch,
  type SearchCatalogue,
  type SearchHistoryEntry,
  type SearchSystem,
} from './api.ts';
import { SYSTEM_WORD, timeZoneOf, useSearchZone, type SearchZone } from './scopeLabels.ts';
import { useQueryHistory } from './useQueryHistory.ts';
import classes from './QueriesDrawer.module.css';
import { formatNumber } from '../../ui/number.ts';

const DELETE: ActionVerb = { verb: 'Delete', past: 'Deleted', progressive: 'Deleting' };
const UPDATE: ActionVerb = { verb: 'Update', past: 'Updated', progressive: 'Updating' };

const OUTCOME_WORD: Record<SearchHistoryEntry['outcome'], string> = {
  COMPLETE: 'Complete',
  PARTIAL: 'Partial',
  STOPPED: 'Stopped',
  FAILED: 'Failed',
  REFUSED: 'Refused',
};

/** The first line of a query, which is what a row shows of it. */
export function firstLine(query: string): string {
  return (
    query
      .split('\n')
      .find((line) => line.trim() !== '')
      ?.trim() ?? ''
  );
}

function dayOf(iso: string, zone: SearchZone, now = new Date()): string {
  const timeZone = timeZoneOf(zone);
  const key = (d: Date) => new Intl.DateTimeFormat('en-CA', { timeZone }).format(d);
  const at = new Date(iso);
  if (key(at) === key(now)) return 'Today';
  if (key(at) === key(new Date(now.getTime() - 86_400_000))) return 'Yesterday';
  return new Intl.DateTimeFormat('en-GB', { timeZone, day: 'numeric', month: 'short' }).format(at);
}

function timeOf(iso: string, zone: SearchZone): string {
  return new Intl.DateTimeFormat('en-GB', {
    timeZone: timeZoneOf(zone),
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).format(new Date(iso));
}

/** A run of identical queries, newest first: the entry to show and how many runs it stands for. */
export interface HistoryRun {
  entry: SearchHistoryEntry;
  ids: string[];
}

/** Consecutive runs of the same query text collapse into one row with a count, so a repeated run is one line. */
export function collapseRuns(items: readonly SearchHistoryEntry[]): HistoryRun[] {
  const runs: HistoryRun[] = [];
  for (const item of items) {
    const last = runs.at(-1);
    if (last && last.entry.query === item.query) last.ids.push(item.id);
    else runs.push({ entry: item, ids: [item.id] });
  }
  return runs;
}

/** The groups of a newest-first list, in order, by the day each entry ran. */
export function groupByDay(items: readonly SearchHistoryEntry[], zone: SearchZone, now = new Date()) {
  const groups: { day: string; items: SearchHistoryEntry[] }[] = [];
  for (const item of items) {
    const day = dayOf(item.ranAt, zone, now);
    const last = groups.at(-1);
    if (last?.day === day) last.items.push(item);
    else groups.push({ day, items: [item] });
  }
  return groups;
}

/**
 * The Queries drawer (design 2.7): saved queries, the caller's history on the server and examples. Choosing any of
 * them places the text in the editor and closes the drawer; none of them runs, because opening a list is not a
 * reason to fan out over the estate.
 */
export function QueriesDrawer({
  opened,
  onClose,
  onLoad,
  onDeleted,
  systems,
  instant,
}: Readonly<{
  opened: boolean;
  onClose: () => void;
  /** Places a query in the editor; `saved` is set when it came from the caller's own saved list. */
  onLoad: (query: string, saved: SavedSearch | null) => void;
  /** A saved query is gone; the editor may still hold it. */
  onDeleted: (id: string) => void;
  /** The systems of the clusters the caller can search; examples for others are left out. */
  systems: ReadonlySet<SearchSystem>;
  /** Opened with the keyboard: no slide. */
  instant: boolean;
}>) {
  const load = (query: string, saved: SavedSearch | null = null) => {
    onLoad(query, saved);
    onClose();
  };
  return (
    <Drawer
      opened={opened}
      onClose={onClose}
      position="left"
      size="26rem"
      title="Queries"
      scrollAreaComponent={FocusableScroll}
      transitionProps={{
        transition: 'slide-right',
        duration: instant ? 0 : undefined,
        timingFunction: 'var(--as-ease-out)',
      }}
    >
      <Tabs defaultValue="saved" keepMounted={false}>
        <Tabs.List aria-label="Queries">
          <Tabs.Tab value="saved">Saved</Tabs.Tab>
          <Tabs.Tab value="history">History</Tabs.Tab>
          <Tabs.Tab value="examples">Examples</Tabs.Tab>
        </Tabs.List>
        <Tabs.Panel value="saved" className={classes.panel}>
          <SavedTab onLoad={load} onDeleted={onDeleted} />
        </Tabs.Panel>
        <Tabs.Panel value="history" className={classes.panel}>
          <HistoryTab onLoad={load} />
        </Tabs.Panel>
        <Tabs.Panel value="examples" className={classes.panel}>
          <ExamplesTab systems={systems} onLoad={load} />
        </Tabs.Panel>
      </Tabs>
    </Drawer>
  );
}

type SavedProps = Readonly<{
  onLoad: (query: string, saved: SavedSearch) => void;
  onDeleted: (id: string) => void;
}>;

function SavedTab({ onLoad, onDeleted }: SavedProps) {
  const saved = useSavedSearches();
  if (saved.isPending) return <LoadingState label="Loading saved queries" blockSize="10rem" />;
  if (saved.isError) return <ErrorState error={saved.error} onRetry={() => void saved.refetch()} />;
  const yours = saved.data.filter((s) => s.mine);
  const shared = saved.data.filter((s) => !s.mine);
  if (saved.data.length === 0) {
    return (
      <EmptyState
        kind="empty"
        title="No saved queries yet"
        description="Save a query you run often from the Save button beside Run. Shared queries from your team appear here too."
      />
    );
  }
  return (
    <>
      <Section title="Yours" headingLevel={3}>
        {yours.length === 0 ? (
          <Text size="sm" c="dimmed">
            You have not saved a query.
          </Text>
        ) : (
          <ul className={classes.list}>
            {yours.map((s) => (
              <SavedRow key={s.id} saved={s} onLoad={onLoad} onDeleted={onDeleted} />
            ))}
          </ul>
        )}
      </Section>
      <Section title="Shared with everyone" headingLevel={3}>
        {shared.length === 0 ? (
          <Text size="sm" c="dimmed">
            Nobody has shared a query.
          </Text>
        ) : (
          <ul className={classes.list}>
            {shared.map((s) => (
              <SavedRow key={s.id} saved={s} onLoad={onLoad} onDeleted={onDeleted} />
            ))}
          </ul>
        )}
      </Section>
    </>
  );
}

function SavedRow({ saved, onLoad, onDeleted }: SavedProps & Readonly<{ saved: SavedSearch }>) {
  const update = useSaveSearch();
  const remove = useDeleteSavedSearch();
  const [renaming, setRenaming] = useState(false);
  const [name, setName] = useState(saved.name);
  const [deleting, setDeleting] = useState(false);
  // Others may hold a shared query's id, and one that is made again has a new one: that is confirmed, not undone.
  const shared = saved.visibility === 'SHARED';

  const change = (changes: { name?: string; visibility?: SavedSearch['visibility'] }) =>
    update.mutate(
      { id: saved.id, name: saved.name, query: saved.query, visibility: saved.visibility, ...changes },
      {
        onSuccess: () => setRenaming(false),
        onError: (error) =>
          notify.failed({
            action: UPDATE,
            subject: `the query "${saved.name}"`,
            cause: error.status === 409 ? `You already have a query called "${changes.name}".` : error.message,
            next: error.status === 409 ? 'Choose another name.' : 'Try again.',
          }),
      },
    );

  // The row goes with the reloaded list, so what follows hangs on the promise, not on the row.
  const deleteIt = () =>
    remove.mutateAsync(saved.id).then(
      () => {
        setDeleting(false);
        onDeleted(saved.id);
        const subject = `the query "${saved.name}"`;
        if (shared) {
          notify.succeeded({ action: DELETE, subject });
          return;
        }
        notify.undoable({
          message: `Deleted ${subject}`,
          subject,
          onUndo: () => update.mutateAsync({ name: saved.name, query: saved.query, visibility: saved.visibility }),
        });
      },
      (error: Error) =>
        notify.failed({
          action: DELETE,
          subject: `the query "${saved.name}"`,
          cause: error.message,
          next: 'Try again.',
        }),
    );

  if (renaming) {
    return (
      <li className={classes.row}>
        <form
          className={classes.rename}
          onSubmit={(e) => {
            e.preventDefault();
            if (name.trim()) change({ name: name.trim() });
          }}
        >
          <TextInput
            aria-label={`New name for "${saved.name}"`}
            value={name}
            maxLength={120}
            data-autofocus
            onChange={(e) => setName(e.currentTarget.value)}
          />
          <Button type="submit" size="compact-sm" loading={update.isPending}>
            Save
          </Button>
          <Button variant="default" size="compact-sm" onClick={() => setRenaming(false)}>
            Cancel
          </Button>
        </form>
      </li>
    );
  }

  return (
    <li className={classes.row}>
      <button type="button" className={classes.load} onClick={() => onLoad(saved.query, saved)}>
        <span className={classes.title}>
          {saved.name}
          {saved.visibility === 'SHARED' ? <StatusBadge>Shared</StatusBadge> : null}
        </span>
        <span className={classes.query}>{firstLine(saved.query)}</span>
        {saved.mine ? null : <span className={classes.meta}>{`Saved by ${saved.owner.name}`}</span>}
        {saved.hiddenClusters > 0 ? (
          <span className={classes.meta}>
            {saved.hiddenClusters === 1 ? '1 hidden cluster' : `${saved.hiddenClusters} hidden clusters`}
          </span>
        ) : null}
      </button>
      {saved.mine ? (
        <>
          <Menu position="bottom-end" withinPortal>
            <Menu.Target>
              <ActionIcon variant="subtle" size="sm" aria-label={`Actions for "${saved.name}"`}>
                <IconDots size={ICON.md} aria-hidden="true" />
              </ActionIcon>
            </Menu.Target>
            <Menu.Dropdown>
              <Menu.Item onClick={() => setRenaming(true)}>Rename</Menu.Item>
              <Menu.Item onClick={() => change({ visibility: saved.visibility === 'SHARED' ? 'PRIVATE' : 'SHARED' })}>
                {saved.visibility === 'SHARED' ? 'Make private' : 'Share with everyone'}
              </Menu.Item>
              <Menu.Item onClick={() => (shared ? setDeleting(true) : void deleteIt())}>Delete</Menu.Item>
            </Menu.Dropdown>
          </Menu>
          <ConfirmDialog
            opened={deleting}
            onClose={() => setDeleting(false)}
            tone="danger"
            title={`Delete saved query "${saved.name}"`}
            consequence="The query is removed for you and for everyone it was shared with. Searches already run are not affected."
            confirmLabel="Delete 1 saved query"
            pending={remove.isPending}
            onConfirm={() => void deleteIt()}
          />
        </>
      ) : null}
    </li>
  );
}

function HistoryTab({ onLoad }: Readonly<{ onLoad: (query: string) => void }>) {
  const history = useQueryHistory();
  const remove = useDeleteSearchHistory();
  const [zone] = useSearchZone();
  const [clearing, setClearing] = useState(false);
  const items = useMemo(() => history.data?.pages.flatMap((p) => p.data) ?? [], [history.data]);
  const groups = useMemo(
    () => groupByDay(items, zone).map((g) => ({ day: g.day, runs: collapseRuns(g.items) })),
    [items, zone],
  );
  if (history.isPending) return <LoadingState label="Loading history" blockSize="10rem" />;
  if (history.isError) return <ErrorState error={history.error} onRetry={() => void history.refetch()} />;
  if (items.length === 0) {
    return (
      <EmptyState
        kind="empty"
        title="Nothing run in the last 30 days"
        description="Queries you run are kept here for 30 days."
      />
    );
  }
  const all = history.hasNextPage
    ? 'Delete all history entries'
    : `Delete ${items.length} history ${items.length === 1 ? 'entry' : 'entries'}`;
  return (
    <>
      {groups.map((group) => (
        <Section key={group.day} title={group.day} headingLevel={3}>
          <ul className={classes.list}>
            {group.runs.map(({ entry, ids }) => (
              <li key={entry.id} className={classes.row}>
                <button type="button" className={classes.load} onClick={() => onLoad(entry.query)}>
                  <span className={classes.meta}>
                    {`${timeOf(entry.ranAt, zone)} · ${OUTCOME_WORD[entry.outcome]} · ${formatNumber(entry.rows)} ${
                      entry.rows === 1 ? 'row' : 'rows'
                    } · ${entry.clusters} ${entry.clusters === 1 ? 'cluster' : 'clusters'}${
                      ids.length > 1 ? ` · run ${ids.length} times` : ''
                    }`}
                  </span>
                  <span className={classes.query}>{firstLine(entry.query)}</span>
                </button>
                <ActionIcon
                  variant="subtle"
                  size="sm"
                  className={classes.remove}
                  aria-label={`Delete ${ids.length > 1 ? `the ${ids.length} entries` : 'the entry'} from ${timeOf(entry.ranAt, zone)}: ${firstLine(entry.query)}`}
                  onClick={() => ids.forEach((id) => remove.mutate(id))}
                >
                  <IconTrash size={ICON.sm} aria-hidden />
                </ActionIcon>
              </li>
            ))}
          </ul>
        </Section>
      ))}
      {history.hasNextPage ? (
        <Button
          variant="default"
          size="compact-sm"
          loading={history.isFetchingNextPage}
          onClick={() => void history.fetchNextPage()}
        >
          Load older
        </Button>
      ) : null}
      <div className={classes.footer}>
        <Text size="xs" c="dimmed">
          Kept for 30 days on the server, visible only to you.
        </Text>
        <Button variant="default" size="compact-sm" onClick={() => setClearing(true)}>
          Clear history
        </Button>
      </div>
      <ConfirmDialog
        opened={clearing}
        onClose={() => setClearing(false)}
        tone="danger"
        title="Clear history"
        consequence="Every entry of your search history is removed from the server. Saved queries are not affected."
        confirmLabel={all}
        pending={remove.isPending}
        onConfirm={() =>
          remove.mutate(undefined, {
            onSuccess: () => setClearing(false),
            onError: (error) =>
              notify.failed({ action: DELETE, subject: 'your history', cause: error.message, next: 'Try again.' }),
          })
        }
      />
    </>
  );
}

const NOTHING = (
  <EmptyState kind="empty" title="Nothing to list" description="This version of Rahdar sent no entries." />
);

const WILDCARDS: Record<SearchSystem, string> = {
  kafka: "* any characters, regex('…')",
  artemis: '* one word, # any words',
  activemq: '* one segment, > the rest',
  rabbitmq: "* any characters, regex('…')",
};

type CatalogueColumn = SearchCatalogue['columns'][number];

const COLUMN_COLUMNS: Column<CatalogueColumn>[] = [
  { id: 'name', header: 'Column', accessor: (c) => c.name, kind: 'code', priority: 'essential' },
  { id: 'type', header: 'Type', accessor: (c) => c.type, kind: 'text', priority: 'high', min: 6, max: 12, grow: false },
  {
    id: 'systems',
    header: 'Systems',
    accessor: (c) => c.systems.map((s) => SYSTEM_WORD[s]).join(', '),
    kind: 'text',
    priority: 'high',
    wrap: true,
  },
];

type CatalogueFunction = SearchCatalogue['functions'][number];

const FUNCTION_COLUMNS: Column<CatalogueFunction>[] = [
  { id: 'signature', header: 'Function', accessor: (f) => f.signature, kind: 'code', priority: 'essential' },
  {
    id: 'description',
    header: 'What it does',
    accessor: (f) => f.description,
    kind: 'text',
    priority: 'high',
    wrap: true,
  },
];

function ExamplesTab({
  systems,
  onLoad,
}: Readonly<{ systems: ReadonlySet<SearchSystem>; onLoad: (query: string) => void }>) {
  const catalogue = useSearchCatalogue();
  if (catalogue.isPending) return <LoadingState label="Loading examples" blockSize="10rem" />;
  if (catalogue.isError) return <ErrorState error={catalogue.error} onRetry={() => void catalogue.refetch()} />;
  const { examples, columns, functions } = catalogue.data;
  const shown = examples.filter((e) => e.systems.length === 0 || e.systems.some((s) => systems.has(s))).slice(0, 4);
  const wildcards = [...systems].map((system) => ({ system, rule: WILDCARDS[system] }));
  return (
    <>
      <Section title="Examples" headingLevel={3}>
        <ul className={classes.list}>
          {shown.map((example) => (
            <li key={example.title} className={classes.row}>
              <button
                type="button"
                className={classes.load}
                title={example.query}
                onClick={() => onLoad(example.query)}
              >
                <span className={classes.title}>
                  {example.title}
                  <span className={classes.use}>Use</span>
                </span>
                <span className={classes.query}>{firstLine(example.query)}</span>
              </button>
            </li>
          ))}
        </ul>
      </Section>
      <Section title="Columns" headingLevel={3}>
        <DataTable
          variant="static"
          label="Columns"
          columnsMenu={false}
          storageKey="sql.catalogue.columns"
          columns={COLUMN_COLUMNS}
          empty={NOTHING}
          data={columns}
          rowKey={(c) => c.name}
          height={{ maxRows: Math.max(columns.length, 1) }}
        />
      </Section>
      <Section title="Wildcards" headingLevel={3}>
        <dl className={classes.terms}>
          {wildcards.map((w) => (
            <div key={w.system}>
              <dt>{SYSTEM_WORD[w.system]}</dt>
              <dd>{w.rule}</dd>
            </div>
          ))}
        </dl>
      </Section>
      <Section title="Functions" headingLevel={3}>
        <DataTable
          variant="static"
          label="Functions"
          columnsMenu={false}
          storageKey="sql.catalogue.functions"
          columns={FUNCTION_COLUMNS}
          empty={NOTHING}
          data={functions}
          rowKey={(f) => f.name}
          height={{ maxRows: Math.max(functions.length, 1) }}
        />
      </Section>
    </>
  );
}
