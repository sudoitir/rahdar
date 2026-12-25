import { useMemo, useState, type ReactNode } from 'react';
import { useElementSize } from '@mantine/hooks';
import { Link } from '@tanstack/react-router';

import { subscriptionRef } from '../../kernel/api/resourceId.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { TimeChart, type ChartLimit, type TimeSeries } from '../../kernel/metrics/TimeChart.tsx';
import { useChartMoments } from '../../kernel/metrics/useChartMoments.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { clockLabel, useServerNow } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import type { ShownWindow } from '../../kernel/time/useTimeWindow.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { useClusters } from '../clusters/index.ts';
import { clustersOf, isKnown, useFiring, usePanelSeries, type Panel, type SeriesAnswer } from './api.ts';
import classes from './Board.module.css';
import { exact, matcherOf, metricOf, short, titleOf, toneOf } from './metrics.ts';
import { huesOf, linesOf, meanOf, type Line } from './series.ts';

/** The plot of a chart and of a figure; the rest of a panel fits what it says. */
const CHART = 200;
const TREND = 56;

/** Where a line leads: the history of what it is, over the same time. */
function LineLink({ line, time }: Readonly<{ line: Line; time: ShownWindow }>) {
  const { cluster, subscription } = line.series;
  // A subscription that is gone has no page to go to.
  if (!cluster || (subscription && !subscription.id)) {
    return (
      <span className={classes.name} title={line.name}>
        {line.name || 'All clusters'}
      </span>
    );
  }
  const subject = subscription?.id ? subscriptionRef({ id: subscription.id, name: subscription.name }) : undefined;
  return (
    <Link
      to={`/clusters/${cluster.id}/metrics` as never}
      search={{ subject, ...time.window } as never}
      className={classes.name}
      title={line.name}
    >
      {line.name}
    </Link>
  );
}

function limitsOf(panel: Panel): ChartLimit[] {
  const format = short(metricOf(panel.metric));
  return [
    ...(panel.warnAt == null
      ? []
      : [{ at: panel.warnAt, tone: 'warning' as const, label: `Warning ${format(panel.warnAt)}` }]),
    ...(panel.criticalAt == null
      ? []
      : [{ at: panel.criticalAt, tone: 'danger' as const, label: `Critical ${format(panel.criticalAt)}` }]),
  ];
}

const goneWords = (count: number) =>
  count === 1 ? '1 cluster is gone or hidden' : `${count} clusters are gone or hidden`;

/** Older than this, a figure is not what it is now, and says of when it is. */
const FRESH_MS = 10 * 60_000;

/** What the answer leaves out, in as few words as say it. */
function gapsOf(panel: Panel, answer: SeriesAnswer, now: number): string[] {
  const said: string[] = [];
  const to = Date.parse(answer.to);
  // A chart has its time on the axis.
  if (panel.kind !== 'CHART' && now - to > FRESH_MS) said.push(`As of ${clockLabel(to, now).replace(/:00$/, '')}`);
  if (answer.more > 0) said.push(`${answer.more} more not drawn`);
  const silent = answer.notReported.map((c) => c.name);
  if (silent.length > 0)
    said.push(`Not reported by ${silent.length > 2 ? `${silent.length} clusters` : silent.join(' and ')}`);
  if (answer.unknownClusters > 0) {
    said.push(goneWords(answer.unknownClusters));
  }
  if (answer.series.some((s) => s.partial)) said.push('Only the subscriptions you may see');
  return said;
}

/** `alone`: the panel is about one cluster, so no row says which. */
type Drawn = Readonly<{
  panel: Panel;
  answer: SeriesAnswer;
  time: ShownWindow;
  alone: boolean;
  /** The clusters it is about; none for all. */
  clusters: string[];
}>;

function Chart({ panel, answer, time, alone, clusters: about }: Drawn) {
  const metric = metricOf(panel.metric);
  const { ends, from, to, lines } = linesOf(answer);
  const many = answer.splitBy !== 'TOTAL';
  const matches = useMemo(() => matcherOf(panel.name), [panel.name]);
  const moments = useChartMoments({ clusters: about, matches, from: answer.from, to: answer.to, live: time.live });
  const [held, setHeld] = useState<Record<string, number>>({});
  const clusters = useClusters().data ?? [];
  const hues = huesOf(held, many ? lines.map((l) => l.key) : [], (key) =>
    answer.splitBy === 'CLUSTER' ? clusters.findIndex((c) => key.startsWith(c.id)) : -1,
  );
  if (Object.keys(hues).join() !== Object.keys(held).join()) setHeld(hues);
  const series: TimeSeries[] = lines.flatMap((l) => [
    {
      key: l.key,
      label: many ? (l.place ? `${l.name}, ${l.place}` : l.name) : l.before ? 'Now' : '',
      values: l.values,
      end: many ? undefined : l.last === null ? '' : short(metric)(l.last),
      weight: many ? ('quiet' as const) : ('strong' as const),
      line: hues[l.key],
    },
    ...(l.before && !many ? [{ key: `${l.key}~`, label: 'Before', values: l.before, weight: 'before' as const }] : []),
  ]);
  return (
    <>
      <TimeChart
        label={titleOf(panel)}
        times={ends}
        series={series}
        format={short(metric)}
        height={CHART}
        fromZero
        window={[from, to]}
        limits={limitsOf(panel)}
        named={!many}
        moments={moments}
        onWindow={(a, b) => time.choose({ from: new Date(a).toISOString(), to: new Date(b).toISOString() })}
      />
      {many && lines.length > 0 ? (
        <ul className={classes.legend} aria-label={`Lines of ${titleOf(panel)}`}>
          {lines.map((l) => (
            <li key={l.key}>
              <i data-line={hues[l.key]} className={classes.swatch} aria-hidden />
              <LineLink line={l} time={time} />
              {l.place && !alone ? <span className={classes.place}>{l.place}</span> : null}
              <span className={classes.value} data-tone={toneOf(panel, l.last)}>
                {l.last === null ? '—' : exact(metric, l.last)}
              </span>
            </li>
          ))}
        </ul>
      ) : null}
    </>
  );
}

/** Now against before, in words and never as a verdict: more is not always worse. */
function changeOf(now: number | null, before: number | null): string | undefined {
  if (now === null || before === null) return undefined;
  if (before === 0) return now === 0 ? 'Same as before' : 'Nothing before';
  const part = Math.round(((now - before) / before) * 100);
  if (part === 0) return 'Same as before';
  return `${Math.abs(part)}% ${part > 0 ? 'more' : 'less'} than before, on average`;
}

const TONE_WORDS = { warning: 'Warning', danger: 'Critical' } as const;

function Figure({ panel, answer, time }: Drawn) {
  const metric = metricOf(panel.metric);
  const { ends, from, to, lines } = linesOf(answer);
  const line = lines[0];
  // As high as the card leaves room for, which is as high as its neighbours are.
  const { ref, height } = useElementSize();
  if (!line) return <p className={classes.none}>No samples</p>;
  const tone = toneOf(panel, line.last);
  const change = line.before ? changeOf(meanOf(line.values), meanOf(line.before)) : undefined;
  return (
    <>
      <p className={classes.figure} data-tone={tone}>
        {line.last === null ? '—' : exact(metric, line.last)}
        {tone ? <StatusBadge tone={tone}>{TONE_WORDS[tone]}</StatusBadge> : null}
      </p>
      {change ? <p className={classes.change}>{change}</p> : null}
      <div ref={ref} className={classes.trend}>
        <TimeChart
          label={titleOf(panel)}
          times={ends}
          series={[
            { key: 'now', label: line.before ? 'Now' : '', values: line.values, weight: 'strong' },
            ...(line.before
              ? [{ key: 'before', label: 'Before', values: line.before, weight: 'before' as const }]
              : []),
          ]}
          format={short(metric)}
          height={Math.max(TREND, height)}
          fromZero
          bare
          window={[from, to]}
          onWindow={(a, b) => time.choose({ from: new Date(a).toISOString(), to: new Date(b).toISOString() })}
        />
      </div>
    </>
  );
}

function Top({ panel, answer, time, alone }: Drawn) {
  const metric = metricOf(panel.metric);
  // The server chose them by the whole window; they are read by what they are now.
  const lines = linesOf(answer).lines.sort((a, b) => (b.last ?? -1) - (a.last ?? -1));
  const most = Math.max(0, ...lines.map((l) => l.last ?? 0));
  if (lines.length === 0) return <p className={classes.none}>No samples</p>;
  return (
    <ol className={classes.top}>
      {lines.map((l) => (
        <li key={l.key}>
          <LineLink line={l} time={time} />
          {l.place && !alone ? <span className={classes.place}>{l.place}</span> : null}
          <span className={classes.value} data-tone={toneOf(panel, l.last)}>
            {l.last === null ? '—' : exact(metric, l.last)}
          </span>
          <span className={classes.bar} data-tone={toneOf(panel, l.last)} aria-hidden>
            <span style={{ inlineSize: `${most > 0 ? ((l.last ?? 0) / most) * 100 : 0}%` }} />
          </span>
        </li>
      ))}
    </ol>
  );
}

const SEVERITY = {
  CRITICAL: { word: 'Critical', tone: 'danger' },
  WARNING: { word: 'Warning', tone: 'warning' },
} as const;

/** The alerts that fire now, whatever the page's time is. */
function Alerts({ panel, cluster }: Readonly<{ panel: Panel; cluster: string | undefined }>) {
  const query = useFiring();
  const seen = useClusters().data;
  const { can } = useCan();
  const names = new Map(seen?.map((c) => [c.id, c.name]));
  const now = useServerNow(30_000);
  if (query.isError && !query.data) return <ErrorState error={query.error} variant="inline" />;
  if (!query.data) return <div className={classes.waiting} aria-busy />;
  const clusters = clustersOf(panel, cluster) ?? [];
  // Of a cluster that cannot be read, "nothing fires" is not known.
  const gone = seen ? clusters.filter((id) => !names.has(id)).length : 0;
  const closed = clusters.filter((id) => names.has(id) && !can('alert:read', id)).map((id) => names.get(id));
  const gaps = [
    ...(query.isError ? ['Could not be read again; this is the last answer'] : []),
    ...(gone > 0 ? [goneWords(gone)] : []),
    ...(closed.length > 0
      ? [`You may not read the alerts of ${closed.length > 2 ? `${closed.length} clusters` : closed.join(' and ')}`]
      : []),
  ];
  const said = gaps.length > 0 ? <p className={classes.gaps}>{gaps.join(' · ')}</p> : null;
  const firing = query.data.filter((a) => clusters.length === 0 || clusters.includes(a.clusterId ?? ''));
  if (firing.length === 0) {
    const known = clusters.length === 0 || gone + closed.length < clusters.length;
    return known ? (
      <>
        <p className={classes.none}>Nothing fires.</p>
        {said}
      </>
    ) : (
      <p className={classes.none}>{gaps.join(' · ')}</p>
    );
  }
  const shown = firing.slice(0, panel.top ?? 8);
  return (
    <>
      <ul className={classes.alerts}>
        {shown.map((a) => {
          const severity = SEVERITY[a.severity as keyof typeof SEVERITY];
          return (
            <li key={a.seq}>
              <StatusBadge tone={severity?.tone}>{severity?.word ?? 'Info'}</StatusBadge>
              <Link to={`/alerts/${a.seq}` as never} className={classes.name} title={a.ruleName}>
                {a.ruleName}
              </Link>
              <span className={classes.place}>
                {names.get(a.clusterId ?? '') ?? ''} <Ago at={a.startedAt} now={now} />
              </span>
            </li>
          );
        })}
        {firing.length > shown.length ? (
          <li>
            <Link to={'/alerts' as never} className={classes.name}>
              {firing.length - shown.length} more
            </Link>
          </li>
        ) : null}
      </ul>
      {said}
    </>
  );
}

function Measured({
  panel,
  time,
  cluster,
}: Readonly<{ panel: Panel; time: ShownWindow; cluster: string | undefined }>) {
  const query = usePanelSeries(panel, time, cluster);
  const now = useServerNow(60_000);
  useDisplayZone();
  if (query.isError && !query.data) {
    return <ErrorState error={query.error} variant="inline" onRetry={() => void query.refetch()} />;
  }
  if (!query.data) return <div className={classes.waiting} aria-busy />;
  const gaps = gapsOf(panel, query.data, now);
  if (query.isError) gaps.unshift('Could not be read again; this is the last answer');
  const clusters = clustersOf(panel, cluster) ?? [];
  const Body = { CHART: Chart, FIGURE: Figure, TOP: Top, ALERTS: Chart, UNKNOWN: Chart }[panel.kind];
  return (
    <>
      <Body panel={panel} answer={query.data} time={time} alone={clusters.length === 1} clusters={clusters} />
      {gaps.length > 0 ? <p className={classes.gaps}>{gaps.join(' · ')}</p> : null}
    </>
  );
}

/** One panel: its title, what can be done with it, and its reading. */
export function BoardPanel({
  panel,
  time,
  cluster,
  actions,
  handle,
}: Readonly<{
  panel: Panel;
  time: ShownWindow;
  /** The page is narrowed to it. */
  cluster: string | undefined;
  actions?: ReactNode;
  /** What the panel is dragged by, before its title. */
  handle?: ReactNode;
}>) {
  const title = titleOf(panel);
  return (
    <>
      <header className={classes.head}>
        {handle}
        <h2 title={title}>{title}</h2>
        {actions}
      </header>
      {!isKnown(panel) ? (
        <p className={classes.none}>A newer release made this panel, and it cannot be drawn here.</p>
      ) : clustersOf(panel, cluster) === null ? (
        <p className={classes.none}>About other clusters.</p>
      ) : panel.kind === 'ALERTS' ? (
        <Alerts panel={panel} cluster={cluster} />
      ) : (
        <Measured panel={panel} time={time} cluster={cluster} />
      )}
    </>
  );
}
