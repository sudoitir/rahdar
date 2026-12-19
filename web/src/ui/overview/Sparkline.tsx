import classes from './Sparkline.module.css';
import { knownSamples, MIN_SPARK_SAMPLES } from './samples.ts';
import { HEIGHT, sparkPaths, WIDTH } from './sparkPaths.ts';

/**
 * A recent trend drawn small, in the neutral chart stroke: no fill, no gradient, no animation, the same in both
 * schemes. A `null` sample is a gap in the line, never a zero, and a sample alone between gaps is a dot.
 * `description` is the whole reading in words (the latest value, the direction, how many intervals are missing),
 * because the line alone says none of it to assistive technology. Fewer than two known samples draw nothing: the
 * caller says so in words.
 */
export function Sparkline({
  values,
  description,
}: Readonly<{ values: readonly (number | null)[]; description: string }>) {
  if (knownSamples(values) < MIN_SPARK_SAMPLES) return null;
  const { line, dots } = sparkPaths(values);
  return (
    <svg
      className={classes.line}
      role="img"
      aria-label={description}
      viewBox={`0 0 ${WIDTH} ${HEIGHT}`}
      preserveAspectRatio="none"
    >
      {line ? <path className={classes.stroke} d={line} /> : null}
      {dots ? <path className={classes.dot} d={dots} /> : null}
    </svg>
  );
}
