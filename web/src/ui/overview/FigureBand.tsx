import { useId, useLayoutEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react';

import { Stat } from '../Stat.tsx';
import classes from './FigureBand.module.css';
import type { OverviewLink } from './links.ts';
import { OverviewAnchor } from './OverviewLink.tsx';
import { packBand } from './bandLayout.ts';
import { knownSamples, MIN_SPARK_SAMPLES } from './samples.ts';
import { Sparkline } from './Sparkline.tsx';

export interface Figure {
  key: string;
  label: string;
  /** Already formatted ("12,400", "5 of 6", "182.5"); `null` when it is not known. */
  value: string | null;
  /** "msg/s"; omitted while the value is not known. */
  unit?: string;
  /** Prefix the value with "at least ". */
  atLeast?: boolean;
  state: 'exact' | 'estimate' | 'not-reported' | 'withheld' | 'unavailable';
  /** Required when `state` is not `exact`. */
  reason?: string | null;
  tone?: 'ok' | 'warn' | 'danger';
  /** A secondary line under a known value: a movement, "last hour". A figure that is not known shows its reason. */
  detail?: ReactNode;
  spark?: { values: readonly (number | null)[]; description: string } | null;
  /** The label becomes this link. */
  link?: OverviewLink | null;
}

export interface FigureBandProps {
  /** What the band is, for assistive technology: "Key figures", "Kafka figures", "Current values". */
  label: string;
  figures: readonly Figure[];
  /**
   * Another band shown just above this one, whose cell width and dividers this band follows when its figures fit one
   * row of that band's tracks: a short band under a long one reads as part of the same instrument, not as one card
   * stretched across the page.
   */
  alignWith?: readonly Figure[];
  loading?: boolean;
}

/** The narrowest a cell gets, in rem: "Not reported" at the figure's size fits, with the cell's padding. */
const MIN_CELL_REM = 9;

/**
 * How many cells fit the width the band may take (its container's, so a band that follows another band is measured
 * like it); every cell in one row until the band has been measured (and in jsdom).
 */
function useMaxColumns() {
  const ref = useRef<HTMLElement>(null);
  const [max, setMax] = useState(Number.POSITIVE_INFINITY);
  useLayoutEffect(() => {
    const band = ref.current;
    const room = band?.parentElement;
    if (!band || !room) return;
    const read = () => {
      const width = room.clientWidth;
      if (width === 0) return;
      const rem = Number.parseFloat(getComputedStyle(document.documentElement).fontSize) || 16;
      const rule = Number.parseFloat(getComputedStyle(band).columnGap) || 0;
      setMax(Math.max(1, Math.floor((width + rule) / (MIN_CELL_REM * rem + rule))));
    };
    read();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(read);
    observer.observe(room);
    return () => observer.disconnect();
  }, []);
  return { ref, max };
}

const ABSENT_LABEL = {
  'not-reported': 'Not reported',
  withheld: 'Withheld',
  unavailable: 'Unavailable',
} as const;

/**
 * A figure that is not known says so in a word, with its reason, and never reads as zero. A figure the system is known
 * not to have (Not reported) is said quietly, so a healthy page of a system without it stays calm. A cell with a link
 * is the link's target as a whole: the name is the one tab stop, and its target is stretched over the cell.
 */
function Cell({
  figure,
  loading,
  span,
  sharedReason,
}: Readonly<{ figure: Figure; loading: boolean; span: number; sharedReason: string | null }>) {
  const { spark } = figure;
  const tooFewSamples = spark != null && knownSamples(spark.values) < MIN_SPARK_SAMPLES;
  let state = figure.state;
  let reason = figure.reason ?? undefined;
  if (tooFewSamples) {
    state = 'unavailable';
    reason = 'Fewer than two samples so far.';
  }
  const known = state === 'exact' || state === 'estimate';
  // The band says a reason every unknown figure shares once, under the cells, instead of once in each.
  if (!known && sharedReason !== null && reason === sharedReason) reason = undefined;
  let value: string | null = null;
  if (known && figure.value !== null) value = figure.atLeast ? `at least ${figure.value}` : figure.value;
  const label = figure.link ? <OverviewAnchor link={figure.link}>{figure.label}</OverviewAnchor> : figure.label;
  const showTrend = spark != null && known && !loading && !tooFewSamples;
  const showDetail = figure.detail != null && known && !loading;
  const style = { gridColumn: `span ${span}` } as CSSProperties;
  return (
    <div
      className={classes.cell}
      style={style}
      data-wide={span > 1 || undefined}
      data-link={(figure.link != null && !loading) || undefined}
      data-quiet={(!loading && state === 'not-reported') || undefined}
      data-tone={figure.tone === 'warn' || figure.tone === 'danger' ? figure.tone : undefined}
    >
      <Stat
        label={label}
        value={value}
        unit={figure.unit}
        unavailableLabel={known ? undefined : ABSENT_LABEL[state as keyof typeof ABSENT_LABEL]}
        unavailableReason={reason}
        caveat={state === 'estimate' ? reason : undefined}
        clampReason
        loading={loading}
      />
      {showTrend ? (
        <div className={classes.trend}>
          <Sparkline values={spark.values} description={spark.description} />
          {showDetail ? <span className={classes.detail}>{figure.detail}</span> : null}
        </div>
      ) : null}
      {!showTrend && showDetail ? <div className={classes.detail}>{figure.detail}</div> : null}
    </div>
  );
}

const isKnown = (figure: Figure) => figure.state === 'exact' || figure.state === 'estimate';

/** The reason every figure that is not known shares, when two or more are not known and all for that one reason. */
function sharedReasonOf(figures: readonly Figure[]): string | null {
  const unknown = figures.filter((figure) => !isKnown(figure));
  if (unknown.length < 2) return null;
  const first = unknown[0].reason ?? null;
  return first !== null && unknown.every((figure) => figure.reason === first) ? first : null;
}

/**
 * A band of key figures: one framed strip, its cells divided by hairlines, so a row of numbers reads as one instrument
 * and not as a wall of cards. Every cell keeps room for its label, its figure and two lines under it (the reason, the
 * trend or the movement), so a reason that arrives later, or the loading state, moves nothing; a reason every unknown
 * figure shares is said once, under the band. Exact figures are
 * plain; an estimate says "at least" and why; a figure that is not known says Not reported, Withheld or Unavailable,
 * with its reason. Tone adds only a rule on the cell's inline start: the words already say what is wrong.
 */
export function FigureBand({ label, figures, alignWith, loading = false }: Readonly<FigureBandProps>) {
  const { ref, max } = useMaxColumns();
  const noteId = useId();
  const packed = packBand(
    figures.map((figure) => figure.spark != null),
    max,
  );
  let { columns, spans } = packed;
  const style: Record<string, string | number> = { '--band-columns': columns };
  let aligned = false;
  if (alignWith && alignWith.length > 0) {
    const tracks = packBand(
      alignWith.map((figure) => figure.spark != null),
      max,
    ).columns;
    if (figures.length > 0 && figures.length < tracks) {
      aligned = true;
      columns = figures.length;
      spans = figures.map(() => 1);
      style['--band-columns'] = columns;
      style['--band-tracks'] = tracks;
    }
  }
  const sharedReason = loading ? null : sharedReasonOf(figures);
  return (
    <div className={classes.root}>
      <section
        ref={ref}
        aria-label={label}
        aria-describedby={sharedReason ? noteId : undefined}
        className={classes.band}
        data-aligned={aligned || undefined}
        style={style as CSSProperties}
      >
        {figures.map((figure, index) => (
          <Cell
            key={figure.key}
            figure={figure}
            loading={loading}
            span={spans[index] ?? 1}
            sharedReason={sharedReason}
          />
        ))}
      </section>
      {sharedReason ? (
        <p id={noteId} className={classes.note}>
          {sharedReason}
        </p>
      ) : null}
    </div>
  );
}
