import { describe, expect, it } from 'vitest';

import { METRIC_RANGES, RANGE_SPEC } from './ranges.ts';

/** ISO-8601 time durations the ranges use, in ms: PT1M, PT5M, PT1H. */
function isoMs(step: string): number {
  const m = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$/.exec(step);
  if (!m) throw new Error(`not a duration: ${step}`);
  return (Number(m[1] ?? 0) * 3600 + Number(m[2] ?? 0) * 60 + Number(m[3] ?? 0)) * 1000;
}

describe('the metric ranges', () => {
  it.each(METRIC_RANGES)('%s asks for the bucket width it quantizes to', (range) => {
    expect(isoMs(RANGE_SPEC[range].step)).toBe(RANGE_SPEC[range].stepMs);
  });

  it('never asks below the 60 s sample floor (ADR-0220), so a read is not adjusted', () => {
    for (const range of METRIC_RANGES) expect(RANGE_SPEC[range].stepMs).toBeGreaterThanOrEqual(60_000);
    expect(RANGE_SPEC['15m'].step).toBe('PT1M');
  });

  it('keeps each window a whole number of buckets', () => {
    for (const range of METRIC_RANGES) expect(RANGE_SPEC[range].windowMs % RANGE_SPEC[range].stepMs).toBe(0);
  });
});
