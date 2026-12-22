import { describe, expect, it } from 'vitest';

import {
  bucketGrid,
  earliest,
  formatCount,
  latest,
  mergeByTimestamp,
  rangeGrid,
  tickFormatter,
  timeAxisProps,
  yAxisProps,
} from './axis.ts';
import { rangeSpec } from '../time/ranges.ts';

function series(points: Array<{ ts: string; value: number; peak?: number }>) {
  return { metric: 'm', kind: 'GAUGE', unit: 'count', points } as never;
}

describe('the metric time axis', () => {
  it('keys points by their instant, so an omitted bucket leaves a hole', () => {
    // 09:00, 09:01, then a five-minute hole, then 09:06.
    const rows = mergeByTimestamp([
      {
        name: 'added',
        series: series([
          { ts: '2026-09-04T09:00:00.000Z', value: 1 },
          { ts: '2026-09-04T09:01:00.000Z', value: 2 },
          { ts: '2026-09-04T09:06:00.000Z', value: 3 },
        ]),
      },
    ]);

    expect(rows.map((r) => r.added)).toEqual([1, 2, 3]);
    // The x value is the instant itself. On the category axis this replaced, the
    // three points were three equal slots and the hole was invisible; here the
    // second interval is five times the first, which is what draws the gap.
    expect(rows[1].ts - rows[0].ts).toBe(60_000);
    expect(rows[2].ts - rows[1].ts).toBe(300_000);
  });

  it('merges two series by instant rather than by position', () => {
    // `acked` is missing the first bucket, so zipping by index would pair its
    // 09:01 value with `added`'s 09:00 one.
    const rows = mergeByTimestamp([
      {
        name: 'added',
        series: series([
          { ts: '2026-09-04T09:00:00.000Z', value: 1 },
          { ts: '2026-09-04T09:01:00.000Z', value: 2 },
        ]),
      },
      { name: 'acked', series: series([{ ts: '2026-09-04T09:01:00.000Z', value: 9 }]) },
    ]);

    expect(rows).toEqual([
      { ts: Date.parse('2026-09-04T09:00:00.000Z'), added: 1 },
      { ts: Date.parse('2026-09-04T09:01:00.000Z'), added: 2, acked: 9 },
    ]);
  });

  it('reads peak from the peak field, and drops a bucket that has none', () => {
    const rows = mergeByTimestamp([
      {
        name: 'peak',
        field: 'peak',
        series: series([
          { ts: '2026-09-04T09:00:00.000Z', value: 1, peak: 4 },
          { ts: '2026-09-04T09:01:00.000Z', value: 2 },
        ]),
      },
    ]);
    expect(rows).toEqual([{ ts: Date.parse('2026-09-04T09:00:00.000Z'), peak: 4 }]);
  });

  it('spans the requested window, not the surviving data', () => {
    const from = Date.parse('2026-09-04T09:00:00.000Z');
    const to = Date.parse('2026-09-04T10:00:00.000Z');
    const props = timeAxisProps('1h', from, to);
    expect(props.type).toBe('number');
    expect(props.scale).toBe('time');
    // A series that stops halfway must render as a half-empty chart rather than
    // one silently rescaled to whatever data arrived.
    expect(props.domain).toEqual([from, to]);
  });

  it('changes tick granularity with the range', () => {
    const at = Date.parse('2026-09-04T09:07:30.000Z');
    expect(tickFormatter('15m')(at)).toMatch(/:\d\d:\d\d$/);
    expect(tickFormatter('7d')(at)).not.toMatch(/:/);
  });

  it('states a window as its bucket, so the two cannot drift', () => {
    expect(rangeSpec('1h')).toEqual({ windowMs: 3_600_000, step: 'PT1M', stepMs: 60_000 });
    expect(rangeSpec('15m').windowMs / rangeSpec('15m').stepMs).toBe(15);
  });

  it('reports the ends of a series, and null when there is nothing to report', () => {
    const s = series([
      { ts: '2026-09-04T09:00:00.000Z', value: 3 },
      { ts: '2026-09-04T09:01:00.000Z', value: 7 },
    ]);
    expect(earliest(s)).toBe(3);
    expect(latest(s)).toBe(7);
    expect(latest(undefined)).toBeNull();
    expect(latest(series([]))).toBeNull();
  });

  it('compacts a depth an axis tick could not otherwise carry', () => {
    expect(formatCount(4200)).toBe('4.2K');
    expect(formatCount(1_500_000)).toBe('1.5M');
  });
});

describe('the compact value axis', () => {
  it('prints five unitless ticks from zero, with room above the top one', () => {
    const props = yAxisProps({ tickFormat: 'compact' });
    expect(props.tickCount).toBe(5);
    expect(props.domain).toEqual([0, 'auto']);
    expect(props.tickFormatter?.(1_500_000)).toBe('1.5M');
    expect(props.tickFormatter?.(4200)).toBe('4.2K');
    expect(props.padding?.top).toBeGreaterThan(0);
  });

  it('keeps the other charts on the plain axis', () => {
    expect(yAxisProps()).not.toHaveProperty('tickFormatter');
    expect(yAxisProps({ integral: true })).toMatchObject({ allowDecimals: false });
  });
});

describe('the bucket grid', () => {
  const T0 = Date.parse('2026-09-04T09:00:00.000Z');

  it('has one slot per bucket from the start up to, not including, the end', () => {
    expect(bucketGrid(T0, T0 + 5 * 60_000, 60)).toEqual([0, 1, 2, 3, 4].map((i) => T0 + i * 60_000));
    expect(bucketGrid(T0, T0, 60)).toEqual([]);
    expect(bucketGrid(T0, T0 + 1000, 0)).toEqual([]);
  });

  it('is as long as the range says its window is', () => {
    expect(rangeGrid('15m', T0, T0 + 15 * 60_000)).toHaveLength(15);
    expect(rangeGrid('1h', T0, T0 + 3_600_000)).toHaveLength(60);
  });

  it('turns a bucket missing from every series into a row with no value, so the line breaks there', () => {
    const grid = bucketGrid(T0, T0 + 5 * 60_000, 60);
    const rows = mergeByTimestamp(
      [
        {
          name: 'added',
          series: series([
            { ts: '2026-09-04T09:00:00.000Z', value: 1 },
            { ts: '2026-09-04T09:01:00.000Z', value: 2 },
            { ts: '2026-09-04T09:04:00.000Z', value: 5 },
          ]),
        },
      ],
      { fill: grid },
    );
    expect(rows).toHaveLength(grid.length);
    expect(rows.map((r) => r.ts)).toEqual(grid);
    expect(rows.map((r) => r.added)).toEqual([1, 2, undefined, undefined, 5]);
  });

  it('does not fill between wider buckets that sit on the grid', () => {
    const rows = mergeByTimestamp(
      [
        {
          name: 'added',
          series: series([
            { ts: '2026-09-04T09:00:00.000Z', value: 1 },
            { ts: '2026-09-04T11:00:00.000Z', value: 2 },
            { ts: '2026-09-04T13:00:00.000Z', value: 3 },
          ]),
        },
      ],
      { fill: bucketGrid(T0, T0 + 5 * 3_600_000, 3_600) },
    );
    expect(rows.map((r) => r.added)).toEqual([1, 2, 3]);
  });

  it('does not fill a window whose points are not on the grid, so a widened bucket leaves no false gaps', () => {
    const rows = mergeByTimestamp([{ name: 'added', series: series([{ ts: '2026-09-04T09:00:30.000Z', value: 1 }]) }], {
      fill: bucketGrid(T0, T0 + 5 * 60_000, 60),
    });
    expect(rows).toHaveLength(1);
  });
});
