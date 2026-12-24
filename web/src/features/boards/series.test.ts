import { describe, expect, it } from 'vitest';

import type { SeriesAnswer } from './api.ts';
import { csvOf, huesOf, linesOf, meanOf } from './series.ts';
import { secondsOf } from '../../kernel/metrics/axis.ts';

const cluster = { id: 'c1', name: 'eu-west', system: 'kafka' };

const answer = (over: Partial<SeriesAnswer>): SeriesAnswer =>
  ({
    metric: 'openbroker.backlog',
    splitBy: 'TOTAL',
    from: '2026-01-01T10:00:30Z',
    to: '2026-01-01T10:03:30Z',
    step: 'PT1M',
    series: [],
    more: 0,
    notReported: [],
    unknownClusters: 0,
    ...over,
  }) as SeriesAnswer;

const series = (points: [string, number][], over: object = {}) =>
  ({ points: points.map(([at, value]) => ({ ts: `2026-01-01T${at}:00Z`, value })), partial: false, ...over }) as never;

describe('an answer on its grid', () => {
  it.each([
    ['PT1M', 60],
    ['PT1H30M', 5_400],
    ['PT24H', 86_400],
    ['P1D', 86_400],
    ['PT0.5S', 0.5],
  ])('reads the width of a bucket, %s', (step, seconds) => {
    expect(secondsOf(step)).toBe(seconds);
  });

  it('puts each value in its bucket and leaves a missing one empty', () => {
    const { ends, lines } = linesOf(answer({ series: [series([['10:00', 4], ['10:02', 6]])] })); // prettier-ignore
    expect(lines[0].values).toEqual([4, null, 6, null]);
    // The open bucket is known up to the end of the window, not past it.
    expect(new Date(ends.at(-1)!).toISOString()).toBe('2026-01-01T10:03:30.000Z');
  });

  it('gives no last value to a line that stopped, and forgives one late bucket', () => {
    const last = (points: [string, number][]) => linesOf(answer({ series: [series(points)] })).lines[0].last;
    expect(last([['10:02', 6]])).toBe(6);
    expect(last([['10:01', 6]])).toBeNull();
  });

  it('names a queue with its virtual host, but not with the default one', () => {
    const named = (subscription: object) =>
      linesOf(answer({ series: [series([], { cluster, subscription })] })).lines[0];
    expect(named({ name: 'orders', within: '/', id: 'x' }).name).toBe('orders');
    expect(named({ name: 'orders', within: 'payments', id: 'x' }).name).toBe('orders · payments');
    expect(named({ name: 'orders', within: '/', id: 'x' }).place).toBe('eu-west');
  });

  it('takes the mean of the values there are', () => {
    expect(meanOf([2, null, 4])).toBe(3);
    expect(meanOf([null])).toBeNull();
  });
});

describe('the hues of lines', () => {
  it('leaves a line its hue when others come and go', () => {
    const first = huesOf({}, ['a', 'b', 'c']);
    expect(first).toEqual({ a: 1, b: 2, c: 3 });
    expect(huesOf(first, ['c', 'd', 'a'])).toEqual({ a: 1, c: 3, d: 2 });
  });

  it('has none past the fifth', () => {
    expect(huesOf({}, ['a', 'b', 'c', 'd', 'e', 'f'])).not.toHaveProperty('f');
  });

  it('gives a cluster the same hue in every chart, whatever its place there', () => {
    const order = ['x', 'y', 'z'];
    const placeOf = (key: string) => order.indexOf(key);
    expect(huesOf({}, ['z', 'x'], placeOf)).toEqual({ x: 1, z: 3 });
    expect(huesOf({}, ['y', 'z'], placeOf)).toEqual({ y: 2, z: 3 });
  });
});

describe('the CSV of a panel', () => {
  it('has a row for each moment and a column for each line', () => {
    const lines = [series([['10:01', 7]], { cluster, subscription: { name: 'orders', within: null, id: 'x' } })];
    const rows = csvOf(answer({ splitBy: 'SUBSCRIPTION', series: lines }), 'Total').split('\r\n');
    expect(rows[0]).toBe('time,orders (eu-west)');
    expect(rows[2]).toBe('2026-01-01T10:02:00.000Z,7');
    expect(rows[1]).toBe('2026-01-01T10:01:00.000Z,');
  });

  it('keeps a name that begins like a formula from being one', () => {
    const lines = [
      series([], { cluster, subscription: { name: '=HYPERLINK("http://x","y")', within: null, id: 'x' } }),
    ];
    expect(csvOf(answer({ series: lines }), 'Total')).toContain('"\'=HYPERLINK(""http://x"",""y"") (eu-west)"');
  });
});
