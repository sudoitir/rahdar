import type { ReactNode } from 'react';

import { Stat } from '../Stat.tsx';
import classes from './FigureBand.module.css';
import type { OverviewLink } from './links.ts';
import { OverviewAnchor } from './OverviewLink.tsx';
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
  /** A secondary line: a movement, "last hour". */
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

const ABSENT_LABEL = {
  'not-reported': 'Not reported',
  withheld: 'Withheld',
  unavailable: 'Unavailable',
} as const;

/** A figure that is not known says so in a word, with its reason, and never reads as zero. */
function Tile({ figure, loading }: Readonly<{ figure: Figure; loading: boolean }>) {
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
  return (
    <div
      className={classes.tile}
      data-wide={spark ? true : undefined}
      data-tone={figure.tone === 'warn' || figure.tone === 'danger' ? figure.tone : undefined}
    >
      <Stat
        label={label}
        value={value}
        unit={figure.unit}
        unavailableLabel={state === 'exact' || state === 'estimate' ? undefined : ABSENT_LABEL[state]}
        unavailableReason={reason}
        caveat={state === 'estimate' ? reason : undefined}
        clampReason
        loading={loading}
      />
      {spark && !loading && !tooFewSamples ? <Sparkline values={spark.values} description={spark.description} /> : null}
      {figure.detail && !loading ? <div className={classes.detail}>{figure.detail}</div> : null}
    </div>
  );
}

/**
 * A band of key figures, one tile each. Exact figures are plain; an estimate says "at least" and why; a figure that is
 * not known says Not reported, Withheld or Unavailable, with its reason. Tone adds only a rule on the tile's inline
 * start: the words already say what is wrong. A figure with a trend spans two tracks.
 */
export function FigureBand({ label, figures, loading = false }: Readonly<FigureBandProps>) {
  return (
    <section aria-label={label} className={classes.band}>
      {figures.map((figure) => (
        <Tile key={figure.key} figure={figure} loading={loading} />
      ))}
    </section>
  );
}
