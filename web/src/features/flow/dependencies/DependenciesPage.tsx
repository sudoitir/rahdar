import { useMemo } from 'react';
import { Button, SegmentedControl } from '@mantine/core';
import { Link, useNavigate, useSearch } from '@tanstack/react-router';

import { NotRefreshed } from '../../../kernel/api/NotRefreshed.tsx';
import { nameOf } from '../../../kernel/api/resourceId.ts';
import { OwnerChip } from '../../../kernel/auth/OwnerChip.tsx';
import { clusterHref } from '../../../kernel/routing/href.ts';
import { DescriptionList } from '../../../ui/DescriptionList.tsx';
import { DetailHead } from '../../../ui/DetailHead.tsx';
import { EmptyState } from '../../../ui/EmptyState.tsx';
import { ErrorState } from '../../../ui/ErrorState.tsx';
import linkClasses from '../../../ui/InlineLink.module.css';
import { LoadingState } from '../../../ui/LoadingState.tsx';
import { Page } from '../../../ui/Page.tsx';
import { PageHeader } from '../../../ui/PageHeader.tsx';
import { Section } from '../../../ui/Section.tsx';
import { Split } from '../../../ui/Split.tsx';
import { DataTable, focusList, MiddleTruncate, type Column } from '../../../ui/table/index.ts';
import { Toolbar } from '../../../ui/Toolbar.tsx';
import { useClusters } from '../../clusters/index.ts';
import { useDependencies, type DependencyThing, type DependencyView } from './api.ts';
import classes from './Dependencies.module.css';
import { DependencyDiagram } from './DependencyDiagram.tsx';
import { doubts, foundWords, keyOf, NAMED_BY_WORD, shownName, TYPE_WORD } from './names.ts';
import { hasStart, type DependencySearch } from './search.ts';
import { StartPicker } from './StartPicker.tsx';

const LIST = 'Dependencies';

type WhatOf = (t: DependencyThing) => string;

/** What each thing is, in the words of the broker it is on. */
function useWhatOf(): WhatOf {
  const clusters = useClusters();
  return useMemo(() => {
    const kinds = new Map((clusters.data ?? []).map((c) => [c.id, c.kinds]));
    return (t) => {
      if (t.namedBy && t.namedBy !== 'CLIENT_ID') return `${TYPE_WORD[t.type]} (${NAMED_BY_WORD[t.namedBy]})`;
      // Where a broker has several, such as classic and quorum queues, the answer does not say which it is.
      const words = new Set(
        kinds
          .get(t.clusterId ?? '')
          ?.filter((k) => k.resourceClass === t.type)
          .map((k) => k.label.singular),
      );
      return words.size === 1 ? [...words][0] : TYPE_WORD[t.type];
    };
  }, [clusters.data]);
}

/** What messages reach it from, or go to from it, one link away. */
function nearOf(view: DependencyView, t: DependencyThing, side: 'from' | 'to') {
  const other = side === 'from' ? 'to' : 'from';
  const byId = new Map(view.things.map((x) => [x.id, x]));
  return view.links
    .filter((l) => l[other] === t.id)
    .flatMap((l) => {
      const thing = byId.get(l[side]);
      return thing ? [{ thing, via: l.via }] : [];
    });
}

function columnsOf(
  view: DependencyView,
  clusterName: (t: DependencyThing) => string,
  whatOf: WhatOf,
): Column<DependencyThing>[] {
  const near = (t: DependencyThing, side: 'from' | 'to') =>
    nearOf(view, t, side)
      .map((n) => shownName(n.thing))
      .join(', ');
  return [
    {
      id: 'name',
      header: 'Name',
      accessor: shownName,
      cell: (t) => (
        <Link
          to="."
          search={(prev: object) => ({ ...prev, open: keyOf(t) }) as never}
          className={`${linkClasses.link} ${linkClasses.quiet}`}
        >
          <MiddleTruncate text={shownName(t)} />
        </Link>
      ),
      kind: 'identifier',
      priority: 'essential',
    },
    { id: 'type', header: 'What', accessor: whatOf, kind: 'status', priority: 'high', groupable: true },
    { id: 'from', header: 'Gets from', accessor: (t) => near(t, 'from'), kind: 'text', priority: 'high' },
    { id: 'to', header: 'Sends to', accessor: (t) => near(t, 'to'), kind: 'text', priority: 'low' },
    {
      id: 'owner',
      header: 'Owner',
      accessor: (t) => t.owner?.name ?? '',
      cell: (t) => <OwnerChip team={t.owner} />,
      kind: 'status',
      badge: true,
      priority: 'high',
    },
    {
      id: 'cluster',
      header: 'Cluster',
      accessor: clusterName,
      kind: 'identifier',
      priority: 'essential',
      groupable: true,
    },
  ];
}

function Near({ title, near, none }: Readonly<{ title: string; near: ReturnType<typeof nearOf>; none: string }>) {
  return (
    <Section title={title} headingLevel={3}>
      <ul className={classes.near}>
        {near.map(({ thing, via }) => (
          <li key={`${thing.id}:${via ?? ''}`}>
            <Link
              to="."
              search={(prev: object) => ({ ...prev, open: keyOf(thing) }) as never}
              className={linkClasses.link}
            >
              {shownName(thing)}
            </Link>
            {via ? ` by ${via.toLowerCase().replaceAll('_', ' ')}` : null}
          </li>
        ))}
        {near.length === 0 ? <li>{none}</li> : null}
      </ul>
    </Section>
  );
}

function ThingPane({
  view,
  thing,
  cluster,
  what,
  onStart,
  onClose,
}: Readonly<{
  view: DependencyView;
  thing: DependencyThing;
  cluster: string;
  what: string;
  onStart: () => void;
  onClose: () => void;
}>) {
  const name = shownName(thing);
  const role = { DESTINATION: 'destination', SUBSCRIPTION: 'subscription', APPLICATION: null, ELSEWHERE: null }[
    thing.type
  ];
  return (
    <>
      <DetailHead
        title={name}
        meta={`${what}, ${cluster}`}
        closeLabel={`Close ${name}`}
        onClose={onClose}
        actions={
          <>
            {!thing.start && thing.type !== 'ELSEWHERE' && thing.name ? (
              <Button size="xs" variant="default" onClick={onStart}>
                Start from this
              </Button>
            ) : null}
            {role && thing.clusterId ? (
              <Button
                size="xs"
                variant="default"
                component={Link}
                to={clusterHref(thing.clusterId, 'flow')}
                search={{ focus: `${role}:${thing.name}` } as never}
              >
                Show in Flow
              </Button>
            ) : null}
          </>
        }
      />
      <div className={classes.pane}>
        {role ? <DescriptionList items={[{ term: 'Owner', value: <OwnerChip team={thing.owner} /> }]} /> : null}
        <Near title="Gets messages from" near={nearOf(view, thing, 'from')} none="Nothing in this answer." />
        <Near title="Sends messages to" near={nearOf(view, thing, 'to')} none="Nothing in this answer." />
      </div>
    </>
  );
}

/** What stops when an application, a destination, a subscription or a cluster goes, and what it needs. */
export function DependenciesPage() {
  const search = useSearch({ strict: false }) as DependencySearch;
  const navigate = useNavigate();
  const clusters = useClusters();
  const answer = useDependencies(search);
  const view = answer.data;
  const whatOf = useWhatOf();
  const started = hasStart(search);
  const needs = search.way === 'needs';

  const write = (patch: DependencySearch, replace = false) =>
    void navigate({ to: '.', replace, search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }) as never });

  const names = useMemo(
    () =>
      new Map([
        ...(clusters.data ?? []).map((c) => [c.id, c.name] as const),
        ...(view?.clusters ?? []).map((c) => [c.id, c.name] as const),
      ]),
    [clusters.data, view],
  );
  const columns = useMemo(() => {
    const nameOfCluster = (id: string | null | undefined) => names.get(id ?? '') ?? '';
    const clusterName = (t: DependencyThing) => {
      if (t.type === 'ELSEWHERE') return 'Not registered';
      if (t.clusterId || !view) return nameOfCluster(t.clusterId);
      // One application wherever it connects: the clusters of what it uses here.
      const used = [...nearOf(view, t, 'from'), ...nearOf(view, t, 'to')].map((n) => nameOfCluster(n.thing.clusterId));
      return [...new Set(used)]
        .filter(Boolean)
        .sort((a, b) => a.localeCompare(b))
        .join(', ');
    };
    return { clusterName, list: view ? columnsOf(view, clusterName, whatOf) : [] };
  }, [view, names, whatOf]);

  const opened = view?.things.find((t) => keyOf(t) === search.open);
  const isCluster = search.type === 'CLUSTER';
  const startName = isCluster
    ? (names.get(search.cluster ?? '') ?? 'This cluster')
    : search.type === 'APPLICATION'
      ? (search.name ?? '')
      : shownName({ type: search.type as DependencyThing['type'], name: search.name ?? '' }) || nameOf(search.name);
  const found = view ? foundWords(view) : '';
  const doubt = view ? doubts(view) : [];
  const others = view?.things.filter((t) => !t.start) ?? [];

  const close = () => {
    if (search.view === 'table') focusList(LIST);
    write({ open: undefined });
  };

  let body;
  if (!started) {
    body = (
      <EmptyState
        kind="empty"
        title="Choose where to start"
        description="Find an application, topic, queue or cluster to see what stops without it."
      />
    );
  } else if (view && others.length === 0) {
    body = (
      <EmptyState
        kind="empty"
        title={needs ? `${startName} needs nothing that was seen` : `Nothing seen depends on ${startName}`}
        description={doubt.length ? doubt.join(' ') : 'Rahdar goes by the connections and routes it has read so far.'}
      />
    );
  } else if (view) {
    body = (
      <>
        {doubt.length ? (
          <ul className={classes.doubts} aria-label="What may be missing">
            {doubt.map((d) => (
              <li key={d}>{d}</li>
            ))}
          </ul>
        ) : null}
        <Split
          detailLabel="Selected"
          onClose={close}
          detail={
            opened ? (
              <ThingPane
                view={view}
                thing={opened}
                cluster={columns.clusterName(opened)}
                what={whatOf(opened)}
                onClose={close}
                onStart={() =>
                  write({
                    type: opened.type as DependencySearch['type'],
                    cluster: opened.clusterId ?? undefined,
                    name: opened.name,
                    by: opened.namedBy ?? undefined,
                    open: undefined,
                  })
                }
              />
            ) : null
          }
          list={
            search.view === 'table' ? (
              <DataTable
                label={LIST}
                storageKey="flow.dependencies"
                height="fill"
                columns={columns.list}
                data={others}
                rowKey={keyOf}
                empty={null}
                onRowClick={(t) => write({ open: keyOf(t) })}
                onFollow={(t) => write({ open: keyOf(t) }, true)}
              />
            ) : (
              <DependencyDiagram view={view} whatOf={whatOf} open={search.open} onOpen={(open) => write({ open })} />
            )
          }
        />
      </>
    );
  } else if (answer.isError) {
    body = <ErrorState error={answer.error} onRetry={() => void answer.refetch()} />;
  } else {
    body = <LoadingState label="Reading what depends on it" />;
  }

  return (
    <Page fill={search.view === 'table' && others.length > 0}>
      <PageHeader title="Dependencies" description="What stops when something goes, and what it needs." />
      <Toolbar
        label="Dependency question"
        start={
          <>
            <StartPicker
              onPick={(start) =>
                write({ type: start.type, cluster: start.cluster, name: start.name, by: start.by, open: undefined })
              }
            />
            <SegmentedControl
              size="xs"
              aria-label="Which way"
              data={[
                { value: 'stops', label: 'What stops without it' },
                { value: 'needs', label: 'What it needs' },
              ]}
              value={needs ? 'needs' : 'stops'}
              onChange={(value) => write({ way: value === 'needs' ? 'needs' : undefined, open: undefined })}
            />
            <SegmentedControl
              size="xs"
              aria-label="View as"
              data={[
                { value: 'diagram', label: 'Diagram' },
                { value: 'table', label: 'Table' },
              ]}
              value={search.view ?? 'diagram'}
              onChange={(value) => write({ view: value === 'table' ? 'table' : undefined })}
            />
          </>
        }
      />
      {started ? <NotRefreshed query={answer} /> : null}
      {started && found ? (
        <Section title={needs ? `${startName} needs ${found}` : `Without ${startName}: ${found}`}>{body}</Section>
      ) : (
        body
      )}
    </Page>
  );
}
