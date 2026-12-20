import type { CSSProperties, ReactNode } from 'react';

import { Stat } from '../../ui/Stat.tsx';
import type { MetricRange } from '../../kernel/time/ranges.ts';
import type { EstateMeasure, EstateOverview } from './api.ts';
import { basisOf, clustersOf, needsAttention } from './clusterState.ts';
import { count, measure } from './figures.ts';
import classes from './KpiBand.module.css';
import { MiniLine } from './MiniLine.tsx';
import { Reasoned } from './Reasoned.tsx';
import { BACKLOG, comparison, find, gridRows, seriesGrid } from './trendData.ts';
import type { SeriesRead } from './Trends.tsx';

type Line = string | { words: string; reason: string };

/** A caption longer than this is shortened to a few words, and its full text moves behind the words. */
const BRIEF = 40;

/**
 * A caption of at most a few words. A long estimate or exclusion keeps its key word ("Estimate", "Excludes 1 cluster")
 * and the full per-cluster detail moves into the reason that words carry: a button a keyboard reaches, which a screen
 * reader hears with the words.
 */
function brief(text: string): Line {
  if (text.length <= BRIEF) return text;
  const excluded = /^excludes (\d+) clusters?/i.exec(text);
  if (excluded) {
    const n = Number(excluded[1]);
    return { words: `Excludes ${n} ${n === 1 ? 'cluster' : 'clusters'}`, reason: text };
  }
  if (/^estimat/i.test(text)) return { words: 'Estimate: see why', reason: text };
  return text;
}

/** One tile: a figure, the words that qualify it, and a slot for a sparkline that is reserved whether it is drawn or not. */
function Tile({
  label,
  value,
  unit,
  unavailableReason,
  lines = [],
  reserve = 0,
  spark,
}: Readonly<{
  label: string;
  value: ReactNode;
  unit?: string;
  unavailableReason?: string;
  lines?: (Line | null | undefined | false)[];
  /** How many lines to hold room for, so a line that arrives later (the backlog's change) moves nothing. */
  reserve?: number;
  spark?: ReactNode;
}>) {
  const shown = lines.filter((l): l is Line => Boolean(l));
  return (
    <div className={classes.tile}>
      <Stat label={label} value={value} unit={unit} unavailableReason={unavailableReason} />
      <div className={classes.lines} style={reserve ? ({ '--as-lines': reserve } as CSSProperties) : undefined}>
        {shown.map((l) => {
          const words = typeof l === 'string' ? l : l.words;
          return (
            <p key={words} className={classes.line}>
              {typeof l === 'string' ? l : <Reasoned words={l.words} reason={l.reason} />}
            </p>
          );
        })}
      </div>
      <div className={classes.spark} aria-hidden="true">
        {spark}
      </div>
    </div>
  );
}

/** A total that may be an estimate or unread: the figure, or "Unavailable" with its reason, never 0. */
function MeasureTile({
  label,
  m,
  extra,
  reserve,
  spark,
}: Readonly<{
  label: string;
  m: EstateMeasure;
  extra?: (Line | null | undefined | false)[];
  reserve?: number;
  spark?: ReactNode;
}>) {
  const shown = measure(m);
  const unknown = shown.accuracy === 'UNAVAILABLE';
  return (
    <Tile
      label={label}
      value={unknown ? null : shown.text}
      unavailableReason={m.reason ?? 'It could not be read.'}
      lines={[
        // An exact figure's reason is an exclusion ("Excludes 1 unreachable"); an estimate's starts with the word.
        !unknown && brief(shown.note ?? m.reason ?? ''),
        ...(extra ?? []),
      ]}
      reserve={reserve}
      spark={spark}
    />
  );
}

/**
 * The clusters line, in the Dashboard's one model of attention: how many need attention (the same clusters the Needs
 * attention list and the cluster panel count), then the health words of the ones that are not OK.
 */
function clusterWords(overview: EstateOverview): string[] {
  const basis = basisOf(overview);
  const clusters = clustersOf(overview);
  // The server's count, or the clusters the panel counts when it is the larger (figures that are not current).
  const needing = Math.max(
    overview.totals.health.needsAttention ?? 0,
    clusters.filter((c) => needsAttention(c, basis)).length,
  );
  const total = overview.totals.clusters;
  const first =
    needing === 0
      ? `All ${count(total)} healthy`
      : `${count(needing)} ${needing === 1 ? 'needs' : 'need'} attention · ${count(Math.max(0, total - needing))} healthy`;
  const rest = healthWords(overview.totals.health);
  return rest ? [first, rest] : [first];
}

/** The health words of the clusters that are not OK: "1 Degraded · 2 Unreachable". */
function healthWords(t: EstateOverview['totals']['health']): string {
  return [
    [t.degraded, 'Degraded'],
    [t.critical, 'Critical'],
    [t.unknown, 'Unknown'],
    [t.unreachable, 'Unreachable'],
  ]
    .filter(([n]) => (n as number) > 0)
    .map(([n, word]) => `${count(n as number)} ${word}`)
    .join(' · ');
}

function FiringTile({ firing }: Readonly<{ firing: EstateOverview['totals']['firingAlerts'] }>) {
  if (firing.state === 'OFF') {
    return (
      <Tile
        label="Firing alerts"
        value="Off"
        lines={[firing.reason ?? 'Alerting is turned off in this installation.']}
      />
    );
  }
  if (firing.state === 'WITHHELD') {
    return (
      <Tile
        label="Firing alerts"
        value="Withheld"
        lines={[firing.reason ?? 'Reading alerts needs the alert:read permission.']}
      />
    );
  }
  const n = firing.count ?? 0;
  const clusters = firing.clusters;
  return (
    <Tile
      label="Firing alerts"
      value={count(n)}
      lines={[
        n > 0 && clusters != null ? `in ${count(clusters)} ${clusters === 1 ? 'cluster' : 'clusters'}` : null,
        firing.reason,
      ]}
    />
  );
}

/**
 * The estate in seven figures: clusters and their health, nodes that answer, backlog, messages in flight, consumers,
 * dead letters and firing alerts. A figure that cannot be read says "Unavailable" and why; an estimate says it is
 * one; a system that does not report a figure is named in a line under it. The backlog tile carries its history and
 * how it changed, only when both windows are well sampled.
 */
export function KpiBand({
  overview,
  read,
  range,
}: Readonly<{ overview: EstateOverview; read: SeriesRead; range: MetricRange }>) {
  const { totals } = overview;
  const backlog = read.data ? find(read.data, BACKLOG) : undefined;
  let spark: ReactNode = null;
  let change: string | null = null;
  if (read.data && backlog && backlog.total.length > 1) {
    const values = gridRows(seriesGrid(read.data), [{ name: 'v', points: backlog.total }]).map((r) => r.v);
    spark = <MiniLine values={values} max={Math.max(0, ...values.filter((v): v is number => v !== null))} />;
    const compared = comparison(backlog, range);
    change = compared.phrase ? compared.text : null;
  }
  const notReachable = totals.nodes.total - totals.nodes.reachable;
  return (
    <section className={classes.band} aria-label="Totals">
      <Tile label="Clusters" value={count(totals.clusters)} lines={clusterWords(overview)} />
      <Tile
        label="Nodes reachable"
        value={count(totals.nodes.reachable)}
        unit={`of ${count(totals.nodes.total)}`}
        lines={[notReachable > 0 && `${count(notReachable)} not reachable`, totals.nodes.reason]}
      />
      {/* Its note and the change against the previous window, which arrives with the history: room for both from the
          start, so the band, and everything under it, holds still. */}
      <MeasureTile label="Backlog" m={totals.backlog} extra={[change]} reserve={2} spark={spark} />
      <MeasureTile label="In flight" m={totals.inFlight} />
      <MeasureTile label="Consumers" m={totals.consumers} />
      <MeasureTile label="Dead letters" m={totals.deadLetters} />
      <FiringTile firing={totals.firingAlerts} />
    </section>
  );
}
