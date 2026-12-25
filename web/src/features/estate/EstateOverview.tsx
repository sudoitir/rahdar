import { useMemo, useState, type ReactNode } from 'react';
import { Button } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';

import { NotRefreshed } from '../../kernel/api/NotRefreshed.tsx';
import { unreadable } from '../../kernel/api/unreadable.ts';
import { pluginClustersOptions } from '../../kernel/clusters/pluginClusters.ts';
import { useFiringNames } from '../../kernel/lanes/api.ts';
import { Calm, Cause, Gaps } from '../../kernel/lanes/Cause.tsx';
import { happeningsOf } from '../../kernel/lanes/happenings.ts';
import { Happenings, HappeningsHead } from '../../kernel/lanes/Happenings.tsx';
import { LaneListHead, LaneRow } from '../../kernel/lanes/LaneRow.tsx';
import rowClasses from '../../kernel/lanes/LaneRows.module.css';
import { LaneTableHead, TABLE_ROAD } from '../../kernel/lanes/LaneTable.tsx';
import table from '../../kernel/lanes/LaneTable.module.css';
import {
  clockOf,
  count,
  duration,
  floorEnd,
  laneWords,
  lowerFirst,
  rate,
  signed,
  signOf,
  standOfRow,
} from '../../kernel/lanes/readings.ts';
import { RowName } from '../../kernel/lanes/RowName.tsx';
import { Signed } from '../../kernel/lanes/Signed.tsx';
import { TroubleRows } from '../../kernel/lanes/TroubleRows.tsx';
import {
  causeOf,
  leadOf,
  ranked,
  silenceBegan,
  stateOf,
  troubleOf,
  unwellOf,
  whereOf,
  type Trouble,
} from '../../kernel/lanes/trouble.ts';
import { formatCount } from '../../kernel/metrics/axis.ts';
import { ChartActions } from '../../kernel/metrics/ChartActions.tsx';
import { useChartMoments } from '../../kernel/metrics/useChartMoments.ts';
import { TimeChart, type ChartMoment } from '../../kernel/metrics/TimeChart.tsx';
import { clockLabel, serverNow } from '../../kernel/time/time.ts';
import { TimeControl } from '../../kernel/time/TimeControl.tsx';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { useTimeWindow, type ShownWindow } from '../../kernel/time/useTimeWindow.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { WideLane } from '../../ui/lane/Lane.tsx';
import { MiddleTruncate } from '../../ui/table/index.ts';
import { NoClusters, RegisterCluster } from '../clusters/index.ts';
import {
  useEstateOverview,
  useEstateSeries,
  type EstateFlowRate,
  type EstateOverview as Overview,
  type EstateSeries,
} from './api.ts';
import classes from './Dashboard.module.css';
import { gapsOf, placedOf, troubledOf, uncovered, type Placed } from './estateTrouble.ts';
import { OverviewSkeleton } from './OverviewSkeleton.tsx';
import { Reasoned } from './Reasoned.tsx';
import { ACKED, ADDED, BACKLOG, find, gridRows, includedClusters, leftOutWords, seriesGrid } from './trendData.ts';

const systemWord = (name: string) => name.replace(/^Apache /, '');

/**
 * The damage: the troubled lane that grows fastest, on the tracks of every other lane of the page but larger, with the
 * scale they all share under it.
 */
function Lead({ trouble }: Readonly<{ trouble: Trouble }>) {
  const lane = trouble.lane!;
  const { arriving, leaving } = lane.reading;
  return (
    <section aria-label={trouble.name}>
      <div className={`${table.row} ${classes.lead}`} data-tone={trouble.tone}>
        <p className={classes.leadFigure}>
          <strong>
            <Signed sign={signOf({ estimate: lane.estimate })}>{count(lane.waiting ?? 0)}</Signed>
          </strong>{' '}
          waiting
        </p>
        <p className={classes.leadName}>
          <Link to={trouble.to} search={trouble.search as never} className={classes.leadLink} title={trouble.name}>
            <MiddleTruncate text={trouble.name} />
          </Link>
          <span className={classes.dim}>
            {[whereOf(trouble), trouble.fact === stateOf(trouble) ? '' : lowerFirst(trouble.fact)]
              .filter(Boolean)
              .join(', ')}
          </span>
        </p>
        <span className={table.rate} data-in>
          {arriving === null ? '' : rate(arriving)}
        </span>
        <div className={table.lane}>
          <WideLane height={56} road={TABLE_ROAD} reading={lane.reading} label={laneWords(lane.reading)} />
        </div>
        <span className={table.rate} data-out>
          {leaving === null ? '' : rate(leaving)}
        </span>
        <span className={`${table.state} ${classes.leadState}`}>{stateOf(trouble)}</span>
      </div>
      <LaneTableHead last="State" />
    </section>
  );
}

/** How many lines of what happened the page holds: the server sends as many changes. */
const HAPPENED = 15;
/** How many lines of trouble the page lists before it asks: past them the clusters are out of sight. */
const LISTED = 10;

/** What else needs the operator, the worst first; a long list waits behind one button. */
function Rest({ items }: Readonly<{ items: Trouble[] }>) {
  const [all, setAll] = useState(false);
  if (items.length === 0) return null;
  // One more line costs what the button does.
  const long = items.length > LISTED + 1;
  return (
    <>
      <TroubleRows items={long && !all ? items.slice(0, LISTED) : items} />
      {long ? (
        <Button
          variant="subtle"
          size="compact-sm"
          className={classes.show}
          aria-expanded={all}
          onClick={() => setAll(!all)}
        >
          {all ? 'Show fewer' : `Show all ${items.length}`}
        </Button>
      ) : null}
    </>
  );
}

/** A cluster's rate: nothing where the system reports none, which the road's dots say, and a word where it is not known. */
function Rate({ flow, out }: Readonly<{ flow: EstateFlowRate; out?: boolean }>) {
  const known = flow.perSecond != null;
  let words: ReactNode = known ? <Signed sign={signOf({ partial: flow.atLeast })}>{rate(flow.perSecond!)}</Signed> : '';
  if (!known && flow.state !== 'NOT_REPORTED') words = flow.state === 'RESTRICTED' ? 'Withheld' : 'Unknown';
  return (
    <span className={table.rate} data-in={!out || undefined} data-out={out}>
      <Reasoned words={words} reason={words && !known ? flow.reason : null} />
    </span>
  );
}

const NODES: Partial<Record<Placed['reachability'], string>> = {
  UNREACHABLE: 'Unreachable',
  NEVER_CONTACTED: 'Not read yet',
};

/** How many clusters the page draws; the rest are on their own page. */
const DRAWN = 24;

/** A large estate keeps the clusters that need the operator, then as many of the others as there is room for. */
const drawnOf = (clusters: Placed[]) =>
  clusters.length <= DRAWN
    ? clusters
    : [...clusters].sort((a, b) => Number(b.needsAttention) - Number(a.needsAttention)).slice(0, DRAWN);

/** The clusters, a line each: what it takes in, holds and gives out, and how many of its nodes answer. */
function Clusters({
  overview,
  clusters,
  troubles,
}: Readonly<{ overview: Overview; clusters: Placed[]; troubles: Trouble[] }>) {
  const drawn = drawnOf(clusters);
  return (
    <section aria-labelledby="dash-clusters">
      <LaneTableHead title={<h2 id="dash-clusters">Clusters</h2>} last="Nodes" />
      <ul className={rowClasses.rows}>
        {drawn.map((c) => {
          const reading = {
            arriving: c.arriving.perSecond ?? null,
            leaving: c.leaving.perSecond ?? null,
            waiting: c.backlog.value ?? null,
            exit: 'open' as const,
            tone: 'quiet' as const,
          };
          // Of a cluster's troubles its lane shows the largest; each of them has a lane of its own above.
          const worst = troubles.find((t) => t.clusterId === c.id && t.lane?.waiting);
          const part = worst && { key: worst.key, name: worst.name, waiting: worst.lane!.waiting!, tone: worst.tone };
          const down = c.nodes.reachable < c.nodes.total;
          const sign = signOf({ estimate: c.backlog.accuracy === 'ESTIMATE', partial: down });
          const words = part ? `, ${count(part.waiting)} of them on ${part.name}` : '';
          const old =
            c.freshness.state === 'STALE' && c.freshness.asOf
              ? `Read ${duration((serverNow() - Date.parse(c.freshness.asOf)) / 1_000)} ago`
              : '';
          return (
            <li key={c.id} className={table.row}>
              <span className={classes.cluster}>
                <RowName name={c.name} to={`/clusters/${c.id}`} place={systemWord(c.system.name)} />
                {old ? <span className={rowClasses.dim}>{old}</span> : null}
              </span>
              <Rate flow={c.arriving} />
              <div className={table.lane}>
                <WideLane
                  height={16}
                  road={TABLE_ROAD}
                  reading={reading}
                  label={`${laneWords(reading)}${words}`}
                  part={part}
                  holds={part && [part]}
                />
              </div>
              <Rate flow={c.leaving} out />
              <span className={`${table.waiting} ${classes.reasoned}`}>
                <Reasoned
                  words={
                    reading.waiting === null ? 'Unavailable' : <Signed sign={sign}>{count(reading.waiting)}</Signed>
                  }
                  reason={c.backlog.reason}
                />
              </span>
              <span className={table.state} data-tone={down ? 'danger' : undefined}>
                {NODES[c.reachability] ?? (down ? `${c.nodes.reachable} of ${c.nodes.total} answer` : c.nodes.total)}
              </span>
            </li>
          );
        })}
      </ul>
      {drawn.length < clusters.length ? (
        <p className={classes.more}>
          <Link to="/clusters">{count(clusters.length - drawn.length)} more clusters</Link>
        </p>
      ) : null}
      <Resting overview={overview} />
    </section>
  );
}

/** How many clusters the line about dead letters names before it counts the rest. */
const NAMED = 3;

/** What rests in the dead-letter and expiry queues, and where: nobody has to act on it, and nobody has to look for it. */
function Resting({ overview }: Readonly<{ overview: Overview }>) {
  const { deadLetters, expired } = overview.totals;
  const holds = ({ deadLetters: d }: Placed) => (d.count ?? 0) + (d.expired ?? 0);
  const clusters = placedOf(overview)
    .filter((c) => holds(c) > 0)
    .sort((a, b) => holds(b) - holds(a));
  const named = clusters.slice(0, NAMED);
  const figures = [
    { of: deadLetters, words: deadLetters.value === 1 ? 'dead letter' : 'dead letters' },
    { of: expired, words: 'expired' },
  ].filter(({ of }) => of.value);
  if (clusters.length === 0 || figures.length === 0) return null;
  return (
    <p className={classes.resting}>
      {figures.map(({ of, words }, i) => (
        <span key={words}>
          {i > 0 ? ' · ' : null}
          <strong>
            <Signed sign={signOf({ estimate: of.accuracy === 'ESTIMATE' })}>{count(of.value!)}</Signed>
          </strong>{' '}
          {words}
        </span>
      ))}
      {' in '}
      {named.map((c, i) => (
        <span key={c.id}>
          {i > 0 ? (i === clusters.length - 1 ? ' and ' : ', ') : null}
          <Link to={`/clusters/${c.id}/dead-letters`} aria-label={`Dead letters in ${c.name}`}>
            {c.name}
          </Link>
        </span>
      ))}
      {clusters.length > NAMED ? ` and ${clusters.length - NAMED} more` : null}
    </p>
  );
}

const HEIGHT = 176;

function Charts({
  time,
  history,
  overview,
  silent,
}: Readonly<{
  time: ShownWindow;
  history: ReturnType<typeof useEstateSeries>;
  overview: Overview;
  silent: Trouble | undefined;
}>) {
  const series = history.data;
  const { backlog } = overview.totals;
  const added = series && find(series, ADDED);
  const left = added && leftOutWords(added);
  const waiting = series && find(series, BACKLOG);
  const unlike = waiting && leftOutWords(waiting);
  const moments = useChartMoments({
    from: time.from!,
    to: time.to!,
    live: time.live,
    enabled: Boolean(time.from && time.to),
  });
  // A chart that could not be read says so in its own place, under its own name, and the rest of the page stays.
  const failed = unreadable(history);
  const instead = failed ? (
    <ErrorState error={history.error} onRetry={() => void history.refetch()} blockSize={`${HEIGHT}px`} />
  ) : (
    <div style={{ blockSize: HEIGHT }} aria-busy />
  );
  return (
    <div className={`${classes.charts} ${classes.history}`}>
      <section aria-labelledby="dash-rate">
        <div className={classes.chartHead}>
          <h2 id="dash-rate">Messages a second</h2>
          {left && series ? (
            <span className={classes.dim}>
              <Reasoned words={`${includedClusters(series, added)} of ${series.clusters} clusters`} reason={left} />
            </span>
          ) : null}
          <span className={classes.range}>
            <ChartActions title="Messages a second" charts={[{ metric: ADDED }, { metric: ACKED }]} />
          </span>
        </div>
        {series && !failed ? (
          <RateChart series={series} overview={overview} silent={silent} moments={moments} />
        ) : (
          instead
        )}
      </section>
      <section aria-labelledby="dash-waiting">
        <div className={classes.chartHead}>
          <h2 id="dash-waiting">Messages waiting</h2>
          {unlike ? (
            <span className={classes.dim}>
              <Reasoned words={`${includedClusters(series, waiting)} of ${series.clusters} clusters`} reason={unlike} />
            </span>
          ) : null}
          {backlog.reason ? (
            <span className={classes.dim}>
              <Reasoned
                words={backlog.accuracy === 'UNAVAILABLE' ? 'Unavailable' : 'Estimate'}
                reason={backlog.reason}
              />
            </span>
          ) : null}
          <span className={classes.range}>
            <TimeControl shown={time} exact={false} />
          </span>
          <ChartActions title="Messages waiting" charts={[{ metric: BACKLOG }]} />
        </div>
        {series && !failed ? (
          <WaitingChart series={series} overview={overview} silent={silent} moments={moments} />
        ) : failed ? (
          <p className={classes.dim}>The history could not be read.</p>
        ) : (
          instead
        )}
      </section>
      <NotRefreshed query={history} />
      {series?.adjustedReason ? <p className={classes.dim}>{series.adjustedReason}</p> : null}
    </div>
  );
}

/** The end of each bucket, and the values of a metric on that grid. */
function onGrid(series: EstateSeries, ...names: string[]) {
  const grid = seriesGrid(series);
  const rows = gridRows(
    grid,
    names.map((name) => ({ name, points: find(series, name)?.total ?? [] })),
  );
  return {
    from: grid[0],
    ends: grid.map((ms) => ms + series.stepSeconds * 1_000),
    values: (name: string) => rows.map((r) => r[name]),
  };
}

/** Where a silence began, when the chart reaches back to it. */
function markOf(silent: Trouble | undefined, from: number) {
  const at = silent?.since ? Date.parse(silent.since) : null;
  return at !== null && at >= from ? { at, label: `${silent!.name} ${silenceBegan(silent!.sinceKind)}` } : undefined;
}

type ChartProps = Readonly<{
  series: EstateSeries;
  overview: Overview;
  silent: Trouble | undefined;
  moments: readonly ChartMoment[];
}>;

function RateChart({ series, overview, silent, moments }: ChartProps) {
  const { from, ends, values } = onGrid(series, ADDED, ACKED);
  const reported = [ADDED, ACKED].some((name) => (find(series, name)?.total.length ?? 0) > 0);
  if (!reported) {
    const reason = find(series, ADDED)?.reason;
    return <p className={classes.dim}>{reason ?? 'No cluster has a rate in this window.'}</p>;
  }
  const partial = placedOf(overview).some((c) => c.arriving.atLeast || c.leaving.atLeast);
  const [arriving, leaving] = [values(ADDED), values(ACKED)];
  return (
    <TimeChart
      label="Messages in and out a second, every cluster"
      height={HEIGHT}
      times={ends}
      format={rate}
      fromZero
      between
      mark={markOf(silent, from)}
      moments={moments}
      series={[
        { key: 'in', label: 'In', values: arriving, end: floorEnd(arriving, partial), weight: 'quiet' },
        { key: 'out', label: 'Out', values: leaving, end: floorEnd(leaving, partial), weight: 'strong' },
      ]}
    />
  );
}

function WaitingChart({ series, overview, silent, moments }: ChartProps) {
  const { from, ends, values } = onGrid(series, BACKLOG);
  // The backlog goes on to the figure the page shows now, so the line ends on the total it is drawn for. A total of
  // other clusters than the history holds is not its next point: the line would jump by what the two do not share.
  const { value: now, accuracy } = overview.totals.backlog;
  const { nodes } = overview.totals;
  const readAt = Date.parse(overview.asOf);
  const history = find(series, BACKLOG);
  const alike =
    history !== undefined &&
    history.leftOut.length + history.leftOutTruncated === 0 &&
    placedOf(overview).every((c) => c.backlog.value != null);
  const live = alike && now != null && readAt > (ends.at(-1) ?? 0);
  const sign = signOf({ estimate: accuracy === 'ESTIMATE', partial: nodes.reachable < nodes.total });
  return (
    <TimeChart
      label="Messages waiting, every cluster"
      height={HEIGHT}
      times={live ? [...ends, readAt] : ends}
      format={formatCount}
      fromZero
      mark={markOf(silent, from)}
      moments={moments}
      series={[
        {
          key: 'waiting',
          label: '',
          values: live ? [...values(BACKLOG), now] : values(BACKLOG),
          end: live ? signed(sign, count(now)) : undefined,
          weight: 'strong',
        },
      ]}
    />
  );
}

/** The largest backlogs that no line above has said yet, and how many more there are. */
function Backlogs({ overview, troubles }: Readonly<{ overview: Overview; troubles: Trouble[] }>) {
  const said = new Set(troubles.map((t) => t.key));
  const { items, truncated } = overview.topBacklogs;
  const backlogs = items.filter((b) => !said.has(`${b.cluster.id}:${b.subscriptionId}`));
  // An empty list is an answer only when every backlog was read.
  const { nodes, backlog } = overview.totals;
  const whole =
    !overview.partial &&
    backlog.value != null &&
    nodes.reachable === nodes.total &&
    placedOf(overview).every((c) => c.backlog.value != null);
  // Where nobody judged how a subscription stands there is no column for it.
  const form = backlogs.some((b) => b.standing) ? 'channel' : 'bare';
  return (
    <section aria-labelledby="dash-backlogs">
      <div className={rowClasses.rows} data-form={form}>
        <LaneListHead
          title={<h2 id="dash-backlogs">{troubles.some((t) => t.lane) ? 'Also waiting' : 'Largest backlogs'}</h2>}
          roads={false}
          state={form === 'channel'}
          rows={backlogs.length > 0}
        />
      </div>
      <ul className={rowClasses.rows} data-form={form}>
        {backlogs.map((b) => {
          const stand = standOfRow(b);
          return (
            <LaneRow
              key={`${b.cluster.id}:${b.subscriptionId}`}
              name={b.name}
              place={b.cluster.name}
              beside={b.destination && b.destination !== b.name ? `on ${b.destination}` : undefined}
              to={`/clusters/${b.cluster.id}/subscriptions`}
              search={{ subscription: b.subscriptionId }}
              reading={{ waiting: stand.waiting, arriving: null, leaving: null, exit: 'open', tone: 'quiet' }}
              sign={signOf({ estimate: b.backlog.accuracy === 'ESTIMATE' })}
              clock={b.standing ? clockOf(stand) : undefined}
              roads={false}
            />
          );
        })}
      </ul>
      {backlogs.length === 0 && truncated === 0 ? (
        <p className={classes.dim}>{whole ? 'Nothing else waits.' : 'Nothing else is known to wait.'}</p>
      ) : null}
      {truncated > 0 ? (
        <p className={classes.more}>
          <Link to="/subscriptions" search={{ sort: '-depth' } as never}>
            {count(truncated)} more
          </Link>
        </p>
      ) : null}
    </section>
  );
}

/** An estate with no message broker is empty only when no plugin adds a cluster either: those are listed above. */
function NoBrokers() {
  const added = useQuery(pluginClustersOptions);
  if (added.isPending || (added.data?.length ?? 0) > 0) return null;
  return <NoClusters action={<RegisterCluster />} />;
}

/**
 * The Dashboard: the cause in one sentence, the lane it hurts most, every cluster as a lane, the last hours, and under
 * them what else waits and what happened. `HomeView` owns the page and its h1. It reads the overview, its history and
 * the names of the firing alerts, however many clusters there are.
 */
export function EstateOverview() {
  const query = useEstateOverview();
  const time = useTimeWindow('1h');
  const history = useEstateSeries(time.window?.range ?? '1h');
  const overview = query.data;
  const firing = useFiringNames(overview?.alertingEnabled ?? true);
  useDisplayZone();
  const clusters = useMemo(() => (overview ? placedOf(overview) : []), [overview]);

  if (!overview) {
    if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} />;
    return <OverviewSkeleton />;
  }
  if (overview.totals.clusters === 0 && overview.systems.length === 0) {
    return <NoBrokers />;
  }

  const alerts = overview.alertingEnabled ? (firing.data?.data ?? []) : [];
  const named = troubleOf(troubledOf(overview, clusters), alerts);
  const troubles = ranked([...named, ...uncovered(overview, named)]);
  const cause = causeOf(troubles);
  const lead = leadOf(troubles);
  const rest = troubles.filter((t) => t !== lead && t !== cause);
  const { nodes, clusters: known } = overview.totals;
  const flagged = clusters.find((c) => c.needsAttention);
  const unwell =
    clusters
      .map((c) => unwellOf({ ...c, level: c.health, answered: c.nodes.reachable, total: c.nodes.total }))
      .find(Boolean) ??
    // Its alert has no name yet, or none this account may read: still not a healthy cluster.
    (flagged && { words: `${flagged.name} needs attention`, tone: 'warning' as const }) ??
    (overview.partial ? { words: 'Not every cluster could be read', tone: 'warning' as const } : undefined);
  const happened = happeningsOf({
    alerts,
    changes: overview.recentChanges.items.map((c) => ({
      id: String(c.id),
      at: c.ts,
      action: c.action,
      subject: c.targetName ?? c.clusterName,
      actor: c.username,
      outcome: c.outcome,
      clusterName: c.clusterName,
      to: `/clusters/${c.clusterId}/audit`,
      search: { event: c.id },
    })),
    clusters: clusters.map((c) => ({ ...c, label: c.name })),
  }).slice(0, HAPPENED);

  return (
    <div className={classes.page}>
      {query.isError || overview.partial ? (
        <p className={classes.stale} role="status">
          {query.isError
            ? `Not current: this was read at ${clockLabel(overview.asOf)}.`
            : overview.partialReasons.join(' ')}{' '}
          <Button variant="default" size="compact-xs" onClick={() => void query.refetch()}>
            Retry
          </Button>
        </p>
      ) : null}
      <div>
        {cause ? (
          <Cause trouble={cause} cluster />
        ) : (
          <Calm
            unwell={unwell}
            beside={`${nodes.reachable} of ${nodes.total} nodes answer, read at ${clockLabel(overview.asOf)}`}
          >
            {known === 1 ? `${clusters[0]?.name ?? 'The cluster'} is healthy.` : `All ${known} clusters are healthy.`}
          </Calm>
        )}
        <Gaps said={gapsOf(overview, clusters, firing)} />
      </div>
      {lead || rest.length > 0 ? (
        <div>
          {lead ? <Lead trouble={lead} /> : null}
          <Rest items={rest} />
        </div>
      ) : null}
      <Clusters overview={overview} clusters={clusters} troubles={troubles} />
      <Charts time={time} history={history} overview={overview} silent={troubles.find((t) => t.silent)} />
      <div className={classes.charts}>
        <Backlogs overview={overview} troubles={troubles} />
        <section aria-labelledby="dash-happened">
          <HappeningsHead id="dash-happened" />
          {overview.recentChanges.state === 'OK' ? null : (
            <p className={classes.dim}>{overview.recentChanges.reason ?? 'The recent changes could not be read.'}</p>
          )}
          <Happenings items={happened} complete={overview.recentChanges.state === 'OK' && !firing.isError} />
        </section>
      </div>
    </div>
  );
}
