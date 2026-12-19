import { useId, useLayoutEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react';

import { Stat } from '../Stat.tsx';
import { StatusBadge } from '../StatusBadge.tsx';
import { useTruncated } from '../useTruncated.ts';
import classes from './FigureBand.module.css';
import type { OverviewLink } from './links.ts';
import { OverviewAnchor } from './OverviewLink.tsx';
import { packBand } from './bandLayout.ts';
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
  /** A trend under the figure; `readouts` (one per value) let the pointer and the keyboard read each interval. */
  spark?: { values: readonly (number | null)[]; description: string; readouts?: readonly string[] } | null;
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
// Wide enough for a nine-character count ("1,125,171") at the figure size, so a number never breaks between digits.
const MIN_CELL_REM = 10;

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

/** The word a figure's tone puts in its cell, so the colour is never the only sign. */
const TONE_WORD = { warn: 'Warning', danger: 'Critical' } as const;
const TONE_BADGE = { warn: 'warning', danger: 'danger' } as const;

const isKnown = (figure: Figure) => figure.state === 'exact' || figure.state === 'estimate';

/** The figure's name on one line; cut, it keeps the whole name in its title. */
function Label({ figure }: Readonly<{ figure: Figure }>) {
  const { ref, truncated } = useTruncated<HTMLSpanElement>(figure.label);
  return (
    <span ref={ref} className={classes.label} title={truncated ? figure.label : undefined}>
      {figure.link ? <OverviewAnchor link={figure.link}>{figure.label}</OverviewAnchor> : figure.label}
    </span>
  );
}

/**
 * A figure that is not known says so quietly at the size of text, never as zero: "—" when it is unavailable,
 * "Withheld" or "Not reported" in a word. Its reason is said under the band (`reasonId`), once for every figure
 * that shares it. A figure the server marks as wrong says so in a word under it, in its cell, which takes the tone's tint.
 * A cell with a link is the link's target as a whole: the name is the one tab stop, stretched over the cell.
 */
function Cell({
  figure,
  loading,
  span,
  reasonId,
}: Readonly<{ figure: Figure; loading: boolean; span: number; reasonId: string | undefined }>) {
  const { spark } = figure;
  const known = isKnown(figure);
  let value: ReactNode = null;
  if (known && figure.value !== null)
    // "at least" is a qualifier, not part of the number: set small before it, so a floor keeps the figure on one line.
    value = figure.atLeast ? (
      <>
        <span className={classes.floor}>at least </span>
        {figure.value}
      </>
    ) : (
      figure.value
    );
  const tone = !loading && known && (figure.tone === 'warn' || figure.tone === 'danger') ? figure.tone : undefined;
  const label = <Label figure={figure} />;
  // A trend's place is held while the figure loads, so the band does not grow when it arrives.
  const showTrend = spark != null && (loading || known);
  const showDetail = figure.detail != null && known && !loading && spark == null;
  const style = { gridColumn: `span ${span}` } as CSSProperties;
  return (
    <div
      className={classes.cell}
      style={style}
      data-wide={span > 1 || undefined}
      data-link={(figure.link != null && !loading) || undefined}
      data-quiet={(!loading && !known) || undefined}
      data-tone={tone}
    >
      <Stat
        label={label}
        value={value}
        unit={figure.unit}
        unavailableLabel={known ? undefined : ABSENT_LABEL[figure.state as keyof typeof ABSENT_LABEL]}
        unavailableMark={figure.state === 'unavailable' ? '—' : undefined}
        describedBy={known ? undefined : reasonId}
        caveat={figure.state === 'estimate' ? (figure.reason ?? undefined) : undefined}
        clampReason
        loading={loading}
      />
      {showTrend ? (
        <Sparkline
          values={loading ? [] : spark.values}
          description={spark.description}
          caption={typeof figure.detail === 'string' ? figure.detail : undefined}
          readouts={spark.readouts}
          loading={loading}
        />
      ) : null}
      {showDetail ? <div className={classes.detail}>{figure.detail}</div> : null}
      {tone ? (
        <div className={classes.toneWord}>
          <StatusBadge tone={TONE_BADGE[tone]}>{TONE_WORD[tone]}</StatusBadge>
        </div>
      ) : null}
    </div>
  );
}

/**
 * The reasons of the figures that are not known, each said once: the figures that share a reason are named before it,
 * unless every unknown figure shares it, when it stands alone.
 */
function reasonsOf(figures: readonly Figure[]): { reason: string; labels: string[] }[] {
  const unknown = figures.filter((figure) => !isKnown(figure));
  const groups = new Map<string, string[]>();
  for (const figure of unknown) {
    const reason = figure.reason?.trim();
    if (reason) groups.set(reason, [...(groups.get(reason) ?? []), figure.label]);
  }
  return [...groups].map(([reason, labels]) => ({ reason, labels }));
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
    // Tracks a row of the band above holds at most: an even layout may count more tracks than figures in a row.
    const tracks = Math.min(
      max,
      packBand(
        alignWith.map((figure) => figure.spark != null),
        max,
      ).columns,
    );
    if (figures.length > 0 && figures.length < tracks) {
      aligned = true;
      columns = figures.length;
      spans = figures.map(() => 1);
      style['--band-columns'] = columns;
      style['--band-tracks'] = tracks;
    }
  }
  const reasons = loading ? [] : reasonsOf(figures);
  const unknownCount = loading ? 0 : figures.filter((figure) => !isKnown(figure)).length;
  const reasonIdOf = (figure: Figure) => {
    const index = reasons.findIndex((group) => group.labels.includes(figure.label));
    return index < 0 ? undefined : `${noteId}-${index}`;
  };
  return (
    <div className={classes.root}>
      <section
        ref={ref}
        aria-label={label}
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
            reasonId={loading || isKnown(figure) ? undefined : reasonIdOf(figure)}
          />
        ))}
      </section>
      {reasons.length > 0 ? (
        <ul className={classes.notes} aria-label={`Why some ${label.toLowerCase()} are not shown`}>
          {reasons.map((group, index) => (
            <li key={group.reason} id={`${noteId}-${index}`}>
              {group.labels.length === unknownCount && unknownCount > 1 ? null : (
                <>
                  <span className={classes.noteLabels}>{group.labels.join(', ')}:</span>{' '}
                </>
              )}
              {group.reason}
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}
