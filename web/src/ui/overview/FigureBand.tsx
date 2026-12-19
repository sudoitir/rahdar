import { useLayoutEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react';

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
  loading?: boolean;
}

/** The narrowest a cell gets, in rem: "Not reported" at the figure's size fits, with the cell's padding. */
const MIN_CELL_REM = 9;

/** How many cells fit the band's width; every cell in one row until the band has been measured (and in jsdom). */
function useMaxColumns() {
  const ref = useRef<HTMLElement>(null);
  const [max, setMax] = useState(Number.POSITIVE_INFINITY);
  useLayoutEffect(() => {
    const band = ref.current;
    if (!band) return;
    const read = () => {
      const width = band.clientWidth;
      if (width === 0) return;
      const rem = Number.parseFloat(getComputedStyle(document.documentElement).fontSize) || 16;
      const rule = Number.parseFloat(getComputedStyle(band).columnGap) || 0;
      setMax(Math.max(1, Math.floor((width + rule) / (MIN_CELL_REM * rem + rule))));
    };
    read();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(read);
    observer.observe(band);
    return () => observer.disconnect();
  }, []);
  return { ref, max };
}

const ABSENT_LABEL = {
  'not-reported': 'Not reported',
  withheld: 'Withheld',
  unavailable: 'Unavailable',
} as const;

/** A figure that is not known says so in a word, with its reason, and never reads as zero. */
function Cell({ figure, loading, span }: Readonly<{ figure: Figure; loading: boolean; span: number }>) {
  const { spark } = figure;
  const tooFewSamples = spark != null && knownSamples(spark.values) < MIN_SPARK_SAMPLES;
  let state = figure.state;
  let reason = figure.reason ?? undefined;
  if (tooFewSamples) {
    state = 'unavailable';
    reason = 'Fewer than two samples so far.';
  }
  const known = state === 'exact' || state === 'estimate';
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

/**
 * A band of key figures: one framed strip, its cells divided by hairlines, so a row of numbers reads as one instrument
 * and not as a wall of cards. Every cell keeps room for its label, its figure and one line under it (the reason, the
 * trend or the movement), so a reason that arrives later, or the loading state, moves nothing. Exact figures are
 * plain; an estimate says "at least" and why; a figure that is not known says Not reported, Withheld or Unavailable,
 * with its reason. Tone adds only a rule on the cell's inline start: the words already say what is wrong.
 */
export function FigureBand({ label, figures, loading = false }: Readonly<FigureBandProps>) {
  const { ref, max } = useMaxColumns();
  const { columns, spans } = packBand(
    figures.map((figure) => figure.spark != null),
    max,
  );
  const style = { '--band-columns': columns } as CSSProperties;
  return (
    <section ref={ref} aria-label={label} className={classes.band} style={style}>
      {figures.map((figure, index) => (
        <Cell key={figure.key} figure={figure} loading={loading} span={spans[index] ?? 1} />
      ))}
    </section>
  );
}
