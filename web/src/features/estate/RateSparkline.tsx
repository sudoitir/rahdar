import { Sparkline } from '@mantine/charts';
import { Text } from '@mantine/core';

import type { EstateRate } from './api.ts';
import classes from './RateSparkline.module.css';

/** Fewer samples than this draw no line: one point is a value, not a trend. */
const MIN_SAMPLES = 2;

/** The sparkline's size in px: one line of a table row. */
export const SPARK_WIDTH = 96;
export const SPARK_HEIGHT = 24;

/**
 * The rate's buckets laid on the window's grid, anchored on the newest sample. A bucket with no data is `null`, so the
 * line breaks there: a missing sample is never drawn as zero.
 */
export function rateSeries(rate: EstateRate): (number | null)[] {
  const step = Math.max(1, rate.stepSeconds) * 1000;
  const length = Math.max(MIN_SAMPLES, Math.ceil(rate.windowSeconds / rate.stepSeconds));
  const stamped = rate.points.map((p) => ({ at: Date.parse(p.ts), value: p.value })).filter((p) => !Number.isNaN(p.at));
  const out: (number | null)[] = Array.from({ length }, () => null);
  const newest = Math.max(...stamped.map((p) => p.at));
  for (const p of stamped) {
    const index = length - 1 - Math.round((newest - p.at) / step);
    if (index >= 0 && index < length) out[index] = p.value;
  }
  return out;
}

const figure = (value: number) => value.toLocaleString(undefined, { maximumFractionDigits: 1 });

/** The last value and the trend in words, for assistive technology. */
export function rateDescription(series: (number | null)[]): string {
  const known = series.filter((v): v is number => v !== null);
  const last = known[known.length - 1];
  const first = known[0];
  let trend = 'steady';
  if (last > first) trend = 'rising';
  else if (last < first) trend = 'falling';
  const gaps = series.length - known.length;
  const gapWords = gaps > 0 ? `, with ${gaps} ${gaps === 1 ? 'interval' : 'intervals'} not sampled` : '';
  return `Messages added over the last hour: latest ${figure(last)}, ${trend}${gapWords}`;
}

/**
 * A cluster's recent rate of messages added, drawn small and in a neutral stroke: no fill, no animation, and a gap
 * wherever samples are missing. What it cannot draw it says in words: too few samples, a caller who may not read
 * every subscription of the cluster, or a rate that could not be read.
 */
export function RateSparkline({ rate }: Readonly<{ rate: EstateRate }>) {
  if (rate.state === 'RESTRICTED') {
    return (
      <Text size="sm" c="dimmed">
        Withheld{rate.reason ? `: ${rate.reason}` : ''}
      </Text>
    );
  }
  if (rate.state === 'NOT_REPORTED') {
    return (
      <Text size="sm" c="dimmed">
        Not reported{rate.reason ? `: ${rate.reason}` : ''}
      </Text>
    );
  }
  if (rate.state === 'UNAVAILABLE') {
    return (
      <Text size="sm" c="dimmed">
        Unavailable{rate.reason ? `: ${rate.reason}` : ''}
      </Text>
    );
  }
  if (rate.state === 'INSUFFICIENT' || rate.points.length < MIN_SAMPLES) {
    return (
      <Text size="sm" c="dimmed">
        Not enough samples
      </Text>
    );
  }
  const series = rateSeries(rate);
  return (
    <Sparkline
      className={classes.line}
      style={{ width: SPARK_WIDTH, height: SPARK_HEIGHT }}
      data={series}
      role="img"
      aria-label={rateDescription(series)}
      color="var(--as-chart-1)"
      withGradient={false}
      fillOpacity={0}
      strokeWidth={1.5}
      connectNulls={false}
      areaProps={{ isAnimationActive: false }}
    />
  );
}
