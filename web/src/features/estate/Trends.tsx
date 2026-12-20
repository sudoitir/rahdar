import { useMemo, type ReactNode } from 'react';
import { Link } from '@tanstack/react-router';
import { LineChart } from '@mantine/charts';
import { Switch, Text } from '@mantine/core';
import { ReferenceArea } from 'recharts';

import type { ApiError } from '../../kernel/api/request.ts';
import { gridProps, labelFormatter, timeAxisProps, yAxisProps, formatInZone } from '../../kernel/metrics/axis.ts';
import { ChartPanel } from '../../kernel/metrics/ChartPanel.tsx';
import { rangeSpec, type MetricRange } from '../../kernel/time/ranges.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { Column } from '../../ui/table/index.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import type { EstateClusterSeries, EstateMetricSeries, EstateSeries } from './api.ts';
import { Disclosure } from './Disclosure.tsx';
import { count, measure, rate } from './figures.ts';
import { MiniLine } from './MiniLine.tsx';
import { Panel } from './Panel.tsx';
import {
  ACKED,
  ADDED,
  BACKLOG,
  comparison,
  find,
  gaps,
  gridRows,
  includedClusters,
  leftOutSummary,
  newest,
  previousLabel,
  seriesGrid,
  type TrendRow,
} from './trendData.ts';
import classes from './Trends.module.css';

/** Both charts and the contributors share one crosshair. */
export const TRENDS_SYNC_ID = 'estate-trends';

/** What a query for the series gives the panels. */
export interface SeriesRead {
  data: EstateSeries | undefined;
  isPending: boolean;
  error: ApiError | null;
  refetch: () => void;
}

const bucketWords = (stepSeconds: number) =>
  stepSeconds >= 3600 ? `${stepSeconds / 3600} h buckets` : `${stepSeconds / 60} min buckets`;

/** What stands in for a plot with nothing in it: every cluster left out, or no samples yet. */
const emptyWords = (metric: EstateMetricSeries | undefined) =>
  metric && metric.leftOut.length > 0
    ? 'Every cluster was left out, so there is nothing to plot. The reasons are listed below.'
    : 'No samples in this window yet.';

const timeOf = (range: MetricRange) => (ms: number) => labelFormatter(range)(ms);

/** The always-visible notes under a chart: what it counts, what it leaves out, why there is no comparison. */
function Notes({ lines }: Readonly<{ lines: (string | null | false | undefined)[] }>) {
  const shown = lines.filter((l): l is string => Boolean(l));
  return (
    <ul className={classes.notes}>
      {shown.map((l) => (
        <li key={l}>{l}</li>
      ))}
    </ul>
  );
}

/** The clusters a metric left out, one per line with the reason, behind a control. */
function LeftOutList({ metric }: Readonly<{ metric: EstateMetricSeries }>) {
  if (metric.leftOut.length === 0) return null;
  return (
    <Disclosure label="Which clusters were left out" openLabel="Hide the clusters left out">
      <ul className={classes.leftOut}>
        {metric.leftOut.map((l) => (
          <li key={l.cluster.id}>
            {l.cluster.name}: {l.reason}
          </li>
        ))}
        {metric.leftOutTruncated > 0 ? <li>and {metric.leftOutTruncated} more</li> : null}
      </ul>
    </Disclosure>
  );
}

/** The window as a table, for anyone who reads figures better than lines. */
function WindowTable({
  label,
  rows,
  names,
  format,
}: Readonly<{
  label: string;
  rows: TrendRow[];
  names: { id: string; header: string }[];
  format: (n: number) => string;
}>) {
  const columns = useMemo<Column<TrendRow>[]>(
    () => [
      {
        id: 'ts',
        header: 'Time',
        accessor: (r) => formatInZone(r.ts, 'MMM D HH:mm'),
        kind: 'time',
        priority: 'essential',
      },
      ...names.map(({ id, header }): Column<TrendRow> => ({
        id,
        header,
        accessor: (r) => (r[id] === null || r[id] === undefined ? 'No samples' : format(r[id])),
        kind: 'number',
        priority: 'high',
      })),
    ],
    [names, format],
  );
  return (
    <Disclosure label="Show this window as a table" openLabel="Hide the table">
      <DataTable
        variant="static"
        label={label}
        columns={columns}
        data={rows}
        rowKey={(r) => String(r.ts)}
        empty={<EmptyState kind="empty" title="No samples" description="This window has no samples." />}
      />
    </Disclosure>
  );
}

interface LineSpec {
  name: string;
  label: string;
  color: string;
  dashed?: boolean;
}

/** One chart on the shared grid: gaps are gaps, the stretch with no samples is shaded, nothing animates. */
function TrendChart({
  series,
  range,
  rows,
  lines,
  format,
  gapOf,
  caption,
}: Readonly<{
  series: EstateSeries;
  range: MetricRange;
  rows: TrendRow[];
  lines: LineSpec[];
  format: (n: number) => string;
  gapOf: string;
  /** The axis's unit, said once above the plot instead of on every tick. */
  caption: string;
}>) {
  const from = Date.parse(series.from);
  const to = Date.parse(series.to);
  const stepMs = series.stepSeconds * 1000;
  const shaded = gaps(rows, gapOf, stepMs);
  return (
    <div className={classes.plot}>
      <span className={classes.caption}>{caption}</span>
      {/* The plot takes what the caption and the legend leave of the panel's fixed height, so neither spills out of
          it onto the notes under the chart. */}
      <div className={classes.chart}>
        <LineChart
          h="100%"
          data={rows}
          dataKey="ts"
          withDots={false}
          connectNulls={false}
          curveType="linear"
          lineChartProps={{ syncId: TRENDS_SYNC_ID }}
          lineProps={{ isAnimationActive: false }}
          valueFormatter={format}
          xAxisProps={timeAxisProps(range, from, to)}
          yAxisProps={yAxisProps({ tickFormat: 'compact' })}
          gridProps={gridProps()}
          // Recharts renders its hidden tooltip before any point is hovered, with no label: say nothing, not "Invalid Date".
          tooltipProps={{
            labelFormatter: (label) =>
              Number.isFinite(Number(label)) && label !== '' ? timeOf(range)(Number(label)) : '',
          }}
          series={lines.map((l) => ({
            name: l.name,
            label: l.label,
            color: l.color,
            ...(l.dashed ? { strokeDasharray: '4 4' } : {}),
          }))}
        >
          {shaded.map(([x1, x2]) => (
            <ReferenceArea key={x1} x1={x1} x2={x2} fill="var(--as-skeleton)" fillOpacity={0.5} ifOverflow="hidden" />
          ))}
        </LineChart>
      </div>
      <ul className={classes.legend} aria-label="Legend">
        {lines.map((l) => (
          <li key={l.name} className={classes.legendItem}>
            <span
              className={classes.swatch}
              data-dashed={l.dashed || undefined}
              style={{ borderBlockStartColor: l.color }}
              aria-hidden
            />
            {l.label}
          </li>
        ))}
      </ul>
    </div>
  );
}

function Headline({ children, change }: Readonly<{ children: React.ReactNode; change: string | null }>) {
  return (
    <p className={classes.headline}>
      {children}
      {change ? <span className={classes.change}>{change}</span> : null}
    </p>
  );
}

/** Messages added and acknowledged per second across the estate, with the previous window drawn dashed. */
function ThroughputPanel({ read, range }: Readonly<{ read: SeriesRead; range: MetricRange }>) {
  useDisplayZone();
  const { data } = read;
  const added = data ? find(data, ADDED) : undefined;
  const acked = data ? find(data, ACKED) : undefined;
  const grid = useMemo(() => (data ? seriesGrid(data) : []), [data]);
  const windowMs = rangeSpec(range).windowMs;
  const rows = useMemo(
    () =>
      data && added
        ? gridRows(grid, [
            { name: 'added', points: added.total },
            { name: 'acked', points: acked?.total ?? [] },
            { name: 'previous', points: added.previous, shiftMs: windowMs },
          ])
        : [],
    [data, added, acked, grid, windowMs],
  );
  const compared = added ? comparison(added, range) : null;
  const now = added ? newest(added.total) : null;
  const empty = !added || added.total.length === 0;
  return (
    <Panel
      title="Throughput"
      about="Messages added and acknowledged per second across the clusters you may read, from samples taken once a minute. Messages are counted once for each subscription they reach."
      asOf={data ? bucketWords(data.stepSeconds) : undefined}
      bound={data && added ? `${includedClusters(data, added)} of ${data.clusters} clusters` : undefined}
    >
      {/* Always laid out, so the chart does not move down when the first read arrives. */}
      <Headline change={data && added && now !== null && compared?.phrase ? compared.text : null}>
        {data && added && now !== null ? (
          <span>
            <span className={classes.figure}>{count(now)}</span> <span className={classes.unit}>msg/s added now</span>
          </span>
        ) : null}
      </Headline>
      <ChartPanel
        bare
        title="Throughput"
        unit="msg/s"
        isPending={read.isPending}
        error={read.error}
        isEmpty={Boolean(data) && empty}
        emptyLabel={emptyWords(added)}
        note={
          data && added ? (
            <>
              <Notes
                lines={[
                  data.adjusted && data.adjustedReason,
                  'Counts each message once for each subscription it reaches.',
                  leftOutSummary(added),
                  compared && compared.phrase === null && compared.text,
                ]}
              />
              <LeftOutList metric={added} />
              <WindowTable
                label="Throughput"
                rows={rows}
                names={[
                  { id: 'added', header: 'Added/s' },
                  { id: 'acked', header: 'Acked/s' },
                  { id: 'previous', header: `Added, ${previousLabel(range)}` },
                ]}
                format={rate}
              />
            </>
          ) : undefined
        }
      >
        {data && added ? (
          <>
            <TrendChart
              series={data}
              range={range}
              rows={rows}
              gapOf="added"
              caption="Messages per second"
              format={rate}
              lines={[
                { name: 'added', label: 'Added/s', color: 'var(--as-chart-1)' },
                { name: 'acked', label: 'Acked/s', color: 'var(--as-chart-2)' },
                { name: 'previous', label: `Added, ${previousLabel(range)}`, color: 'var(--as-chart-3)', dashed: true },
              ]}
            />
          </>
        ) : null}
      </ChartPanel>
    </Panel>
  );
}

/** The estate's backlog over the range, an estimate wherever a system only reports lag. */
function BacklogPanel({ read, range }: Readonly<{ read: SeriesRead; range: MetricRange }>) {
  useDisplayZone();
  const { data } = read;
  const metric = data ? find(data, BACKLOG) : undefined;
  const grid = useMemo(() => (data ? seriesGrid(data) : []), [data]);
  const windowMs = rangeSpec(range).windowMs;
  const rows = useMemo(
    () =>
      data && metric
        ? gridRows(grid, [
            { name: 'backlog', points: metric.total },
            { name: 'previous', points: metric.previous, shiftMs: windowMs },
          ])
        : [],
    [data, metric, grid, windowMs],
  );
  const compared = metric ? comparison(metric, range) : null;
  const now = metric ? newest(metric.total) : null;
  const estimate = metric?.accuracy === 'ESTIMATE';
  const format = (n: number) => `${estimate ? '≈ ' : ''}${count(n)}`;
  const headline =
    metric && now !== null ? measure({ value: now, accuracy: metric.accuracy, reason: metric.reason }) : null;
  return (
    <Panel
      title="Backlog"
      about="Messages waiting across the clusters you may read, from samples taken once a minute. Kafka reports lag, so the total is an estimate whenever a Kafka cluster is part of it."
      asOf={data ? bucketWords(data.stepSeconds) : undefined}
      bound={data && metric ? `${includedClusters(data, metric)} of ${data.clusters} clusters` : undefined}
    >
      <Headline change={headline && compared?.phrase ? compared.text : null}>
        {headline ? (
          <span>
            <span className={classes.figure}>{headline.text}</span> <span className={classes.unit}>messages now</span>
          </span>
        ) : null}
      </Headline>
      <ChartPanel
        bare
        title="Backlog"
        unit="messages"
        isPending={read.isPending}
        error={read.error}
        isEmpty={Boolean(data) && (!metric || metric.total.length === 0)}
        emptyLabel={emptyWords(metric)}
        note={
          data && metric ? (
            <>
              <Notes
                lines={[
                  data.adjusted && data.adjustedReason,
                  estimate && `Estimate: ${metric.reason ?? 'includes Kafka lag.'}`,
                  leftOutSummary(metric),
                  compared && compared.phrase === null && compared.text,
                ]}
              />
              <LeftOutList metric={metric} />
              <WindowTable
                label="Backlog"
                rows={rows}
                names={[
                  { id: 'backlog', header: 'Backlog' },
                  { id: 'previous', header: `Backlog, ${previousLabel(range)}` },
                ]}
                format={format}
              />
            </>
          ) : undefined
        }
      >
        {data && metric ? (
          <TrendChart
            series={data}
            range={range}
            rows={rows}
            gapOf="backlog"
            caption={estimate ? 'Messages, estimated' : 'Messages'}
            format={format}
            lines={[
              { name: 'backlog', label: 'Backlog', color: 'var(--as-chart-1)' },
              { name: 'previous', label: `Backlog, ${previousLabel(range)}`, color: 'var(--as-chart-3)', dashed: true },
            ]}
          />
        ) : null}
      </ChartPanel>
    </Panel>
  );
}

/** The "Over time" header's control: switches the contributors strip on; with one cluster in the charts there is nothing to split. */
export function SplitToggle({
  checked,
  clusters,
  onChange,
}: Readonly<{ checked: boolean; clusters: number | undefined; onChange: (next: boolean) => void }>) {
  const disabled = clusters !== undefined && clusters <= 1;
  return (
    <div className={classes.split}>
      <Switch
        // md is 24px tall: the default sm is 20px, under the 24px target size axe asks for.
        size="md"
        label="Show the largest contributors"
        checked={checked && !disabled}
        disabled={disabled}
        onChange={(e) => onChange(e.currentTarget.checked)}
      />
      {disabled ? <span className={classes.reason}>Only one cluster reports throughput</span> : null}
    </div>
  );
}

function ContributorList({
  title,
  metric,
  grid,
  range,
  format,
  color,
}: Readonly<{
  title: string;
  metric: EstateMetricSeries | undefined;
  grid: number[];
  range: MetricRange;
  format: (n: number) => string;
  color?: string;
}>) {
  if (!metric) return null;
  const rowsOf = (points: EstateClusterSeries['points']) => gridRows(grid, [{ name: 'v', points }]).map((r) => r.v);
  const lines = metric.top.map((t) => ({ t, values: rowsOf(t.points) }));
  const others = metric.others ? rowsOf(metric.others.points) : null;
  const max = Math.max(
    0,
    ...lines.flatMap((l) => l.values.filter((v): v is number => v !== null)),
    ...(others ?? []).filter((v): v is number => v !== null),
  );
  return (
    <div>
      <Text size="sm" fw="strong">
        {title}
      </Text>
      <ul className={classes.list}>
        {lines.map(({ t, values }) => (
          <li key={t.cluster.id} className={classes.contributor}>
            <Link
              to={`/clusters/${t.cluster.id}/metrics`}
              search={{ range }}
              className={`${linkClasses.link} ${classes.name}`}
            >
              {t.cluster.name}
            </Link>
            <MiniLine values={values} max={max} stroke={color} />
            <span className={classes.mean}>{format(t.mean)}</span>
          </li>
        ))}
        {others && metric.others ? (
          <li className={classes.contributor}>
            <span className={classes.name}>Others ({metric.others.clusters})</span>
            <MiniLine values={others} max={max} stroke="var(--as-chart-3)" />
            <span className={classes.mean}> </span>
          </li>
        ) : null}
      </ul>
    </div>
  );
}

/** The biggest clusters behind the two charts: one ink on one scale, top five and the rest together. */
export function ContributorStrip({ read, range }: Readonly<{ read: SeriesRead; range: MetricRange }>) {
  const { data } = read;
  if (!data) return null;
  const grid = seriesGrid(data);
  const backlog = find(data, BACKLOG);
  const estimate = backlog?.accuracy === 'ESTIMATE';
  return (
    <Panel
      title="Largest contributors"
      about="The clusters that add the most messages and hold the largest backlogs in this window: the top five by their mean, and the others together. Lines share one scale within a list."
      asOf={`Mean over ${range}`}
    >
      <div className={classes.lists}>
        <ContributorList
          title="Busiest by messages added"
          metric={find(data, ADDED)}
          grid={grid}
          range={range}
          format={rate}
        />
        <ContributorList
          title="Largest backlogs"
          metric={backlog}
          grid={grid}
          range={range}
          format={(n) => `${estimate ? '≈ ' : ''}${count(n)}`}
        />
      </div>
    </Panel>
  );
}

/** The Dashboard's "Over time": throughput and backlog side by side, on one shared crosshair. */
export function Trends({
  read,
  range,
  control,
}: Readonly<{ read: SeriesRead; range: MetricRange; control?: ReactNode }>) {
  return (
    <Section title="Over time" actions={control}>
      <div className={classes.charts}>
        <ThroughputPanel read={read} range={range} />
        <BacklogPanel read={read} range={range} />
      </div>
    </Section>
  );
}
