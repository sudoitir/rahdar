import { useMemo, useState, type KeyboardEvent, type PointerEvent } from 'react';
import { BarChart } from '@mantine/charts';
import { ActionIcon, Tooltip } from '@mantine/core';
import { IconChartBar, IconTable } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import { notify } from '../../ui/notify.ts';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import type { SearchHistogramEvent, SearchPlan } from './api.ts';
import { betweenTimePredicate } from './queryEdits.ts';
import { formatAbsoluteRange, useSearchZone, type SearchZone } from './scopeLabels.ts';
import { writeClause } from './scopeWrite.ts';
import classes from './HistogramBand.module.css';
import { formatNumber } from '../../ui/number.ts';

const SERIES_COLORS = ['var(--as-series-1)', 'var(--as-series-2)', 'var(--as-series-3)', 'var(--as-series-4)'];
const OTHER_COLOR = 'var(--as-series-5)';

interface Bucket {
  at: number;
  [series: string]: number;
}

interface Shaped {
  buckets: Bucket[];
  series: { name: string; label: string; color: string }[];
}

/** The top four clusters by count, then one "Other": the colour follows the cluster's rank in this window only. */
export function shapeHistogram(h: SearchHistogramEvent, names: ReadonlyMap<string, string>): Shaped {
  const total = (counts: number[]) => counts.reduce((a, b) => a + b, 0);
  const ranked = [...h.series].sort((a, b) => total(b.counts) - total(a.counts));
  const top = ranked.slice(0, SERIES_COLORS.length);
  const rest = ranked.slice(SERIES_COLORS.length);
  const length = Math.max(h.other.length, ...h.series.map((s) => s.counts.length), 0);
  const buckets: Bucket[] = Array.from({ length }, (_, i) => {
    const bucket: Bucket = { at: h.from + i * h.bucketMs };
    top.forEach((s, n) => {
      bucket[`s${n}`] = s.counts[i] ?? 0;
    });
    bucket.other = (h.other[i] ?? 0) + rest.reduce((sum, s) => sum + (s.counts[i] ?? 0), 0);
    return bucket;
  });
  const series = top.map((s, n) => ({
    name: `s${n}`,
    label: names.get(s.clusterId) ?? s.clusterId,
    color: SERIES_COLORS[n] ?? OTHER_COLOR,
  }));
  if (rest.length > 0 || total(h.other) > 0) series.push({ name: 'other', label: 'Other', color: OTHER_COLOR });
  return { buckets, series };
}

/** A window longer than this names the year on its ticks, so "1 Jan" is never read as this year's. */
const YEAR_MS = 365 * 86_400_000;

export function tick(at: number, bucketMs: number, zone: SearchZone, spanMs = 0): string {
  const options: Intl.DateTimeFormatOptions =
    bucketMs >= 86_400_000
      ? spanMs > YEAR_MS
        ? { month: 'short', year: 'numeric' }
        : { day: 'numeric', month: 'short' }
      : { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', ...(bucketMs < 60_000 ? { second: '2-digit' } : {}) };
  return new Intl.DateTimeFormat('en-GB', { ...options, ...(zone === 'utc' ? { timeZone: 'UTC' } : {}) }).format(at);
}

/**
 * The matches over time, stacked by cluster (design 2.5). Dragging over the band, or Shift+arrows with the band focused
 * and Enter, selects a range and rewrites the query's time clause to it: it does not run, and a toast offers Undo.
 */
export function HistogramBand({
  histogram,
  names,
  query,
  plan,
  untimed = 0,
  onlyCluster = null,
  caption = null,
  onQueryChange,
}: Readonly<{
  /** The cluster the view is narrowed to: the bars show its matches only, never the whole result. */
  onlyCluster?: string | null;
  /** What the bars count that the grid does not, when the grid holds a sample. */
  caption?: string | null;
  /** Rows with no timestamp: they have no place on the axis, so the band counts them in words instead. */
  untimed?: number;
  histogram: SearchHistogramEvent | null;
  names: ReadonlyMap<string, string>;
  query: string;
  plan: SearchPlan | null;
  onQueryChange: (text: string) => void;
}>) {
  const [zone] = useSearchZone();
  const [asTable, setAsTable] = useState(false);
  const [hidden, setHidden] = useState<ReadonlySet<string>>(new Set());
  // The buckets of the selection, inclusive, and where the keyboard caret is.
  const [range, setRange] = useState<{ anchor: number; head: number } | null>(null);
  const [caret, setCaret] = useState(0);
  const [dragging, setDragging] = useState(false);

  const shaped = useMemo(() => {
    if (!histogram) return null;
    const scoped = onlyCluster
      ? { ...histogram, series: histogram.series.filter((s) => s.clusterId === onlyCluster), other: [] }
      : histogram;
    return shapeHistogram(scoped, names);
  }, [histogram, names, onlyCluster]);
  // Nothing to draw yet: the band takes no room, so the grid is not pushed down when the first answer arrives. No match
  // either: the grid's empty state says so once, with what to do, so the band does not repeat it in a second line.
  if (!histogram || !shaped) return null;
  const counted = shaped.buckets.some((b) => Object.entries(b).some(([key, value]) => key !== 'at' && value > 0));
  if (!counted) return null;
  const count = shaped.buckets.length;
  const span = count * histogram.bucketMs;
  const low = range ? Math.min(range.anchor, range.head) : 0;
  const high = range ? Math.max(range.anchor, range.head) : 0;

  const apply = () => {
    if (!range || !plan) return;
    const from = new Date(histogram.from + low * histogram.bucketMs);
    const to = new Date(histogram.from + (high + 1) * histogram.bucketMs);
    const next = writeClause(query, plan, plan.time.clause, betweenTimePredicate(from, to));
    setRange(null);
    if (next === null || next === query) return;
    onQueryChange(next);
    notify.undoable({
      message: `Time set to ${formatAbsoluteRange(from.toISOString(), to.toISOString(), zone)}.`,
      onUndo: () => onQueryChange(query),
    });
  };

  // The slider's value is the bucket under the keyboard caret, spoken as its time, or as the range being selected.
  const at = Math.min(caret, count - 1);
  const stamp = (bucket: number) => new Date(histogram.from + bucket * histogram.bucketMs).toISOString();
  const spoken = range
    ? formatAbsoluteRange(stamp(low), stamp(high + 1), zone)
    : formatAbsoluteRange(stamp(at), stamp(at + 1), zone);

  const bucketAt = (e: PointerEvent<HTMLDivElement>) => {
    const box = e.currentTarget.getBoundingClientRect();
    const ratio = box.width > 0 ? (e.clientX - box.left) / box.width : 0;
    return Math.max(0, Math.min(count - 1, Math.floor(ratio * count)));
  };

  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
      e.preventDefault();
      const next = Math.max(0, Math.min(count - 1, caret + (e.key === 'ArrowRight' ? 1 : -1)));
      setCaret(next);
      setRange(e.shiftKey ? { anchor: range?.anchor ?? caret, head: next } : null);
    } else if (e.key === 'Enter') {
      if (range) {
        e.preventDefault();
        apply();
      }
    } else if (e.key === 'Escape' && range) {
      e.preventDefault();
      e.stopPropagation();
      setRange(null);
    }
  };

  const visible = shaped.series.filter((s) => !hidden.has(s.name));
  const toggle = (name: string) =>
    setHidden((prev) => {
      const next = new Set(prev);
      if (next.has(name)) next.delete(name);
      else next.add(name);
      return next;
    });

  return (
    <div className={classes.band} data-as-drawn-rows="">
      <div className={classes.bar}>
        <ul className={classes.legend} aria-label="Series">
          {shaped.series.map((s) => (
            <li key={s.name}>
              <button
                type="button"
                className={classes.key}
                aria-pressed={!hidden.has(s.name)}
                onClick={() => toggle(s.name)}
              >
                <span className={classes.swatch} style={{ background: s.color }} aria-hidden />
                {s.label}
              </button>
            </li>
          ))}
        </ul>
        {caption ? <span className={classes.untimed}>{caption}</span> : null}
        {untimed > 0 ? (
          <span className={caption ? classes.aside : classes.untimed}>
            {untimed === 1 ? '1 row has no time' : `${formatNumber(untimed)} rows have no time`}
          </span>
        ) : null}
        <Tooltip label={asTable ? 'Show as chart' : 'Show as table'}>
          <ActionIcon
            variant="subtle"
            size="sm"
            aria-label={asTable ? 'Show as chart' : 'Show as table'}
            onClick={() => setAsTable((v) => !v)}
          >
            {asTable ? <IconChartBar size={ICON.md} aria-hidden /> : <IconTable size={ICON.md} aria-hidden />}
          </ActionIcon>
        </Tooltip>
      </div>
      {asTable ? (
        <BucketTable shaped={shaped} bucketMs={histogram.bucketMs} zone={zone} span={span} />
      ) : (
        <div
          role="slider"
          tabIndex={0}
          aria-orientation="horizontal"
          aria-valuemin={0}
          aria-valuemax={count - 1}
          aria-valuenow={at}
          aria-valuetext={spoken}
          aria-label="Matches over time. Shift plus the arrow keys select a time range, Enter sets it on the query."
          className={classes.brush}
          data-dragging={dragging || undefined}
          onKeyDown={onKeyDown}
          onPointerDown={(e) => {
            if (e.button !== 0) return;
            e.currentTarget.setPointerCapture?.(e.pointerId);
            const at = bucketAt(e);
            setDragging(true);
            setCaret(at);
            setRange({ anchor: at, head: at });
          }}
          onPointerMove={(e) => {
            if (dragging) setRange((r) => (r ? { ...r, head: bucketAt(e) } : r));
          }}
          onPointerUp={() => {
            setDragging(false);
            if (range && range.anchor !== range.head) apply();
            else setRange(null);
          }}
        >
          <BarChart
            h="100%"
            data={shaped.buckets}
            dataKey="at"
            type="stacked"
            withYAxis={false}
            withTooltip={false}
            withLegend={false}
            gridAxis="y"
            series={visible.map((s) => ({ name: s.name, label: s.label, color: s.color }))}
            xAxisProps={{ tickFormatter: (v: number) => tick(v, histogram.bucketMs, zone, span), minTickGap: 32 }}
            gridProps={{ stroke: 'var(--as-chart-grid)' }}
            barChartProps={{ barCategoryGap: '12%' }}
            // A few wide buckets read as columns, not slabs; many narrow ones keep their own width.
            barProps={{ isAnimationActive: false, maxBarSize: 28 }}
          />
          {range ? (
            <span
              className={classes.selection}
              style={{ '--from': low / count, '--span': (high - low + 1) / count } as React.CSSProperties}
              aria-hidden
            />
          ) : null}
        </div>
      )}
    </div>
  );
}

function BucketTable({
  shaped,
  bucketMs,
  zone,
  span,
}: Readonly<{ shaped: Shaped; bucketMs: number; zone: SearchZone; span: number }>) {
  const columns = useMemo<Column<Bucket>[]>(
    () => [
      {
        id: 'at',
        header: 'Bucket start',
        accessor: (b) => tick(b.at, bucketMs, zone, span),
        kind: 'time',
        priority: 'essential',
      },
      ...shaped.series.map<Column<Bucket>>((s) => ({
        id: s.name,
        header: s.label,
        accessor: (b) => b[s.name] ?? 0,
        kind: 'number',
        priority: 'high',
      })),
    ],
    [shaped, bucketMs, zone, span],
  );
  return (
    <DataTable
      variant="static"
      label="Matches per time bucket"
      columns={columns}
      data={shaped.buckets}
      rowKey={(b) => String(b.at)}
      empty={<EmptyState kind="empty" title="No buckets" description="The window holds no matches." />}
      height={{ maxRows: 4 }}
    />
  );
}
