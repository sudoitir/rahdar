import { useState, type KeyboardEvent, type PointerEvent } from 'react';

import classes from './Sparkline.module.css';
import { knownSamples, MIN_SPARK_SAMPLES } from './samples.ts';
import { HEIGHT, sparkPaths, WIDTH } from './sparkPaths.ts';

export interface SparklineProps {
  values: readonly (number | null)[];
  /** The whole reading in words (the latest value, the direction, how many intervals are missing). */
  description: string;
  /** The window under the line: "last hour". The sample count joins it when samples are missing. */
  caption?: string;
  /**
   * Each interval's reading in words ("11:40 · 150 msg/s", "11:42 · no sample"), one per value. Given, the line is a
   * tab stop: the pointer or the arrow keys move a cursor over it and the caption reads the interval under it.
   */
  readouts?: readonly string[];
  /** Holds the line's place while the figure loads. */
  loading?: boolean;
}

const lastKnown = (values: readonly (number | null)[]) => {
  for (let i = values.length - 1; i >= 0; i--) if (values[i] !== null) return i;
  return values.length - 1;
};

/**
 * A recent trend drawn small, in the neutral chart stroke: no fill, no gradient, no animation. A missing sample is a
 * gap in the line, never a zero, with a faint run along the floor under it, and a sample alone between gaps is a dot.
 * Under the line, its window and, when samples are missing, how many it has ("3 of 30 samples"); with too few
 * samples for a trend, it says so in words. With `readouts`, the pointer and the arrow keys read each interval: the
 * caption shows it, and a keyboard move is announced. Its place is the same in every state, so nothing moves.
 */
export function Sparkline({ values, description, caption, readouts, loading = false }: Readonly<SparklineProps>) {
  const [active, setActive] = useState<number | null>(null);
  const known = knownSamples(values);
  const drawable = !loading && known >= MIN_SPARK_SAMPLES;
  const readable = drawable && readouts !== undefined && readouts.length === values.length;

  let words = caption ?? '';
  if (!loading && !drawable) words = 'Not enough samples for a trend';
  else if (!loading && known < values.length)
    // The count alone: with the window beside it, a narrow cell cut the line mid-word. The window is in the name.
    words = `${known} of ${values.length} samples`;
  const readout = readable && active !== null ? readouts[active] : null;

  const move = (index: number) => {
    setActive(Math.min(values.length - 1, Math.max(0, index)));
  };
  const onPointerMove = (event: PointerEvent<HTMLDivElement>) => {
    const box = event.currentTarget.getBoundingClientRect();
    if (box.width === 0) return;
    move(Math.round(((event.clientX - box.left) / box.width) * (values.length - 1)));
  };
  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    const from = active ?? lastKnown(values);
    const step = { ArrowLeft: -1, ArrowRight: 1 }[event.key];
    if (step !== undefined) move(from + step);
    else if (event.key === 'Home') move(0);
    else if (event.key === 'End') move(values.length - 1);
    else return;
    event.preventDefault();
  };

  const geometry = drawable ? sparkPaths(values) : null;
  const cursor = geometry && active !== null ? geometry.x(active) : null;
  const point = geometry && active !== null ? values[active] : null;
  return (
    <div className={classes.root}>
      {readable ? (
        // A cursor the arrow keys move over the intervals: a slider, whose value text a screen reader announces.
        <div
          className={classes.plot}
          role="slider"
          aria-label={description}
          aria-orientation="horizontal"
          aria-valuemin={0}
          aria-valuemax={values.length - 1}
          aria-valuenow={active ?? lastKnown(values)}
          aria-valuetext={readouts[active ?? lastKnown(values)]}
          tabIndex={0}
          onPointerMove={onPointerMove}
          onPointerLeave={() => setActive(null)}
          onFocus={() => move(active ?? lastKnown(values))}
          onBlur={() => setActive(null)}
          onKeyDown={onKeyDown}
        >
          <Drawing geometry={geometry} cursor={cursor} point={point} />
        </div>
      ) : (
        <div
          className={classes.plot}
          role={drawable ? 'img' : undefined}
          aria-label={drawable ? description : undefined}
          aria-hidden={drawable ? undefined : true}
        >
          <Drawing geometry={geometry} cursor={null} point={null} />
        </div>
      )}
      <span className={classes.caption} aria-hidden={readout !== null || undefined}>
        {readout ?? (words || '\u00a0')}
      </span>
    </div>
  );
}

function Drawing({
  geometry,
  cursor,
  point,
}: Readonly<{ geometry: ReturnType<typeof sparkPaths> | null; cursor: number | null; point: number | null }>) {
  if (!geometry) return null;
  return (
    <svg className={classes.line} aria-hidden="true" viewBox={`0 0 ${WIDTH} ${HEIGHT}`} preserveAspectRatio="none">
      {geometry.gaps ? <path className={classes.gap} d={geometry.gaps} /> : null}
      {cursor !== null ? <path className={classes.cursor} d={`M${cursor.toFixed(2)} 0V${HEIGHT}`} /> : null}
      {geometry.line ? <path className={classes.stroke} d={geometry.line} /> : null}
      {geometry.dots ? <path className={classes.dot} d={geometry.dots} /> : null}
      {cursor !== null && point !== null ? (
        <path className={classes.point} d={`M${cursor.toFixed(2)} ${geometry.y(point).toFixed(2)}h0`} />
      ) : null}
    </svg>
  );
}
