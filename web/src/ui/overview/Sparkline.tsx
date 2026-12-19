import { Sparkline as Line } from '@mantine/charts';

import classes from './Sparkline.module.css';
import { knownSamples, MIN_SPARK_SAMPLES } from './samples.ts';

/**
 * A recent trend drawn small, in the neutral chart stroke: no fill, no gradient, no animation. A `null` sample is a
 * gap in the line, never a zero. `description` is the whole reading in words (the latest value, the direction, how
 * many intervals are missing), because the line alone says none of it to assistive technology. Fewer than two known
 * samples draw nothing: the caller says so in words.
 */
export function Sparkline({
  values,
  description,
}: Readonly<{ values: readonly (number | null)[]; description: string }>) {
  if (knownSamples(values) < MIN_SPARK_SAMPLES) return null;
  return (
    <Line
      className={classes.line}
      data={[...values]}
      role="img"
      aria-label={description}
      color="var(--as-chart-1)"
      withGradient={false}
      fillOpacity={0}
      strokeWidth={1.5}
      connectNulls={false}
      areaProps={{ isAnimationActive: false }}
    />
  );
}
