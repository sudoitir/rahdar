import { useId, useMemo, useState } from 'react';
import { Button, Input, NativeSelect, SegmentedControl } from '@mantine/core';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { environmentNames as namesOf, type EstateOverview } from './api.ts';
import { attentionRows, type AttentionRowData } from './attentionVerdict.ts';
import { ClusterCard } from './ClusterCard.tsx';
import { ClusterTable } from './ClusterTable.tsx';
import {
  applyFilter,
  cardIds,
  clustersOf,
  folds,
  basisOf,
  groupBySystem,
  type Cluster,
  type SystemClusters,
} from './clusterState.ts';
import { AttentionTile, ClusterTile } from './ClusterTile.tsx';
import classes from './Clusters.module.css';
import { count, measure } from './figures.ts';
import { Panel } from './Panel.tsx';
import { useDashboardSearch } from './useDashboardSearch.ts';

/** The finding to show on each cluster: a health finding over an alert, since it says more about the cluster. */
function findingsByCluster(items: AttentionRowData[]): Map<string, AttentionRowData> {
  const out = new Map<string, AttentionRowData>();
  for (const item of items) {
    if (!item.clusterId) continue;
    const held = out.get(item.clusterId);
    if (!held || (held.kind === 'ALERT' && item.kind !== 'ALERT')) out.set(item.clusterId, item);
  }
  return out;
}

/** What the folded healthy clusters of one system add up to, one line. */
function foldLine(system: string, healthy: Cluster[]): string {
  const n = healthy.length;
  const noun = n === 1 ? 'cluster' : 'clusters';
  const known = healthy.filter((c) => c.backlog.accuracy !== 'UNAVAILABLE' && c.backlog.value != null);
  const estimate = known.some((c) => c.backlog.accuracy === 'ESTIMATE');
  const sum = known.reduce((s, c) => s + (c.backlog.value ?? 0), 0);
  let backlog = 'backlog unavailable';
  if (known.length > 0) {
    const text = measure({ value: sum, accuracy: estimate ? 'ESTIMATE' : 'EXACT' }).text;
    const partial = known.length < n ? `, ${n - known.length} unread` : '';
    backlog = `backlog ${text}${estimate ? ' (estimate)' : ''}${partial}`;
  }
  return `${count(n)} healthy ${system} ${noun}: all reachable and live · ${backlog}`;
}

function SystemGroup({
  group,
  cards,
  folded,
  now,
  alertingEnabled,
  names,
  findings,
  stalled,
}: Readonly<{
  group: SystemClusters;
  cards: ReadonlySet<string>;
  folded: boolean;
  now: number;
  alertingEnabled: boolean;
  names: ReadonlyMap<string, string>;
  findings: ReadonlyMap<string, AttentionRowData>;
  stalled: ReadonlyMap<string, readonly string[]>;
}>) {
  const [shown, setShown] = useState(false);
  const total = group.attention.length + group.healthy.length;
  const needing = group.attention.length;
  const nameOf = (c: Cluster) => (c.environmentId ? names.get(c.environmentId) : undefined);
  const carded = group.attention.filter((c) => cards.has(c.id));
  const tiled = group.attention.filter((c) => !cards.has(c.id));
  const open = !folded || shown;
  return (
    <section aria-label={group.name}>
      <h3 className={classes.groupTitle}>
        {group.name}
        <span className={classes.groupCount}>
          {total} {total === 1 ? 'cluster' : 'clusters'}
          {needing > 0 ? `, ${needing} ${needing === 1 ? 'needs' : 'need'} attention` : ''}
        </span>
      </h3>
      {carded.length > 0 ? (
        <ul className={classes.cards}>
          {carded.map((c) => (
            <ClusterCard
              key={c.id}
              cluster={c}
              environmentName={nameOf(c)}
              now={now}
              alertingEnabled={alertingEnabled}
              finding={findings.get(c.id)}
              stalled={stalled.get(c.id)}
            />
          ))}
        </ul>
      ) : null}
      {tiled.length > 0 ? (
        <ul className={classes.tiles}>
          {tiled.map((c) => (
            <AttentionTile key={c.id} cluster={c} now={now} finding={findings.get(c.id)} stalled={stalled.get(c.id)} />
          ))}
        </ul>
      ) : null}
      {folded && group.healthy.length > 0 ? (
        <div className={classes.fold}>
          <span>{foldLine(group.name, group.healthy)}</span>
          <Button variant="default" size="compact-xs" aria-expanded={shown} onClick={() => setShown((s) => !s)}>
            {shown ? 'Hide' : `Show ${count(group.healthy.length)}`}
          </Button>
        </div>
      ) : null}
      {open && group.healthy.length > 0 ? (
        <ul className={classes.tiles}>
          {group.healthy.map((c) => (
            <ClusterTile key={c.id} cluster={c} environmentName={nameOf(c)} now={now} />
          ))}
        </ul>
      ) : null}
    </section>
  );
}

/**
 * The clusters grouped by system. Clusters that need attention come first, as cards while there are twelve or fewer
 * and as one-line tiles beyond that; healthy ones are quiet tiles, folded into one line per system above 96. The
 * filters narrow this panel only, and say so. `?view=table` shows every cluster, with its rate, in one table.
 */
export function ClusterGrid({ overview, now }: Readonly<{ overview: EstateOverview; now: number }>) {
  const { search, update } = useDashboardSearch();
  const names = useMemo(() => namesOf(overview), [overview]);
  const basis = useMemo(() => basisOf(overview), [overview]);
  const all = useMemo(() => clustersOf(overview), [overview]);
  const visible = useMemo(
    () => applyFilter(all, { system: search.system, env: search.env, health: search.health }, basis),
    [all, search.system, search.env, search.health, basis],
  );
  const groups = useMemo(() => groupBySystem(visible, basis), [visible, basis]);
  const cards = useMemo(() => cardIds(groups), [groups]);
  const findings = useMemo(() => findingsByCluster(attentionRows(overview, now)), [overview, now]);
  const healthyOnView = groups.reduce((n, g) => n + g.healthy.length, 0);
  const folded = folds(healthyOnView, search.healthy);
  const filtered = Boolean(search.system || search.env || search.health);
  const clear = () => update({ system: undefined, env: undefined, health: undefined });
  const healthLabel = useId();
  const viewLabel = useId();
  const environments = overview.environments.filter((e) => all.some((c) => c.environmentId === e.id));

  let body;
  if (visible.length === 0 && filtered) {
    body = <EmptyState kind="filtered" title="No cluster matches these filters" onClearFilters={clear} />;
  } else if (search.view === 'table') {
    body = (
      <ClusterTable clusters={visible} now={now} alertingEnabled={overview.alertingEnabled} environmentNames={names} />
    );
  } else {
    body = (
      <div className={classes.groups}>
        {groups.map((g) => (
          <SystemGroup
            key={g.id}
            group={g}
            cards={cards}
            folded={folded}
            now={now}
            alertingEnabled={overview.alertingEnabled}
            names={names}
            findings={findings}
            stalled={basis.stalled}
          />
        ))}
      </div>
    );
  }

  return (
    <Panel
      title="Clusters by system"
      about="Every cluster you may read, grouped by system, the ones that need attention first. The filters here narrow this panel only: needs attention, the totals and the charts always cover the whole estate."
      bound={`${count(visible.length)} of ${count(overview.totals.clusters)} clusters`}
      to="/clusters"
      linkLabel="Open clusters"
    >
      <div className={classes.filters}>
        <div className={classes.filterGroup}>
          <NativeSelect
            size="xs"
            w="12rem"
            label="System"
            value={search.system ?? ''}
            onChange={(e) => update({ system: e.currentTarget.value || undefined })}
            data={[
              { value: '', label: 'All' },
              ...overview.systems.map(({ system }) => ({ value: system.id, label: system.name })),
            ]}
          />
          <NativeSelect
            size="xs"
            w="12rem"
            label="Environment"
            value={search.env ?? ''}
            onChange={(e) => update({ env: e.currentTarget.value || undefined })}
            data={[{ value: '', label: 'All' }, ...environments.map((e) => ({ value: e.id, label: e.name }))]}
          />
          <Input.Wrapper size="xs" label="Health" labelProps={{ id: healthLabel }}>
            <SegmentedControl
              size="xs"
              classNames={{ root: classes.segmented }}
              aria-labelledby={healthLabel}
              value={search.health ?? 'all'}
              onChange={(v) => update({ health: v === 'all' ? undefined : (v as 'attention' | 'healthy') })}
              data={[
                { value: 'all', label: 'All' },
                { value: 'attention', label: 'Needs attention' },
                { value: 'healthy', label: 'Healthy' },
              ]}
            />
          </Input.Wrapper>
        </div>
        <Input.Wrapper size="xs" label="View" labelProps={{ id: viewLabel }}>
          <SegmentedControl
            size="xs"
            classNames={{ root: classes.segmented }}
            aria-labelledby={viewLabel}
            value={search.view}
            onChange={(v) => update({ view: v === 'table' ? 'table' : undefined })}
            data={[
              { value: 'cards', label: 'Cards' },
              { value: 'table', label: 'Table' },
            ]}
          />
        </Input.Wrapper>
      </div>
      {overview.clustersTruncated > 0 ? (
        <Notice tone="info" title={`${count(all.length)} of ${count(overview.totals.clusters)} clusters are shown`}>
          The most urgent are listed first. {count(overview.clustersTruncated)} more{' '}
          {overview.clustersTruncated === 1 ? 'is' : 'are'} not listed here; open Clusters in the sidebar to see them
          all.
        </Notice>
      ) : null}
      {body}
    </Panel>
  );
}
