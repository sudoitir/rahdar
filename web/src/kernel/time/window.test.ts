import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { setDisplayZone } from './timezone.ts';
import {
  carriedWindow,
  carriesWindow,
  carryWindow,
  parseMoment,
  rangeOfWidth,
  readWindow,
  windowLabel,
  withoutWindow,
} from './window.ts';

const from = '2026-12-24T14:00:00.000Z';
const to = '2026-12-24T14:20:00.000Z';

beforeEach(() => {
  globalThis.sessionStorage.clear();
  setDisplayZone('UTC');
});
afterEach(() => globalThis.sessionStorage.clear());

describe('readWindow', () => {
  it('reads a range, or two instants, which win over a range', () => {
    expect(readWindow({ range: '6h' })).toEqual({ range: '6h' });
    expect(readWindow({ range: '6h', from, to })).toEqual({ from, to });
    expect(readWindow({ from })).toEqual({ from });
  });

  it('ignores what it cannot use', () => {
    expect(readWindow({})).toBeUndefined();
    expect(readWindow({ range: '3d' })).toBeUndefined();
    expect(readWindow({ from: 'x', to: 7 })).toBeUndefined();
    expect(readWindow({ from: to, to: from })).toBeUndefined();
  });
});

describe('carriesWindow', () => {
  const opened = (search: Record<string, unknown>, options?: Parameters<typeof carriesWindow>[0]) =>
    carriesWindow(options)({ search, next: (s) => s });

  it('gives a page opened without a window the one last looked at', () => {
    expect(opened({ type: 'a' })).toEqual({ type: 'a' });
    carryWindow({ from, to });
    expect(opened({ type: 'a' })).toEqual({ type: 'a', from, to });
    carryWindow(undefined);
    expect(opened({ type: 'a' })).toEqual({ type: 'a' });
  });

  it('leaves the window an address names', () => {
    carryWindow({ range: '24h' });
    expect(opened({ range: '1h' })).toEqual({ range: '1h' });
    expect(opened({ from })).toEqual({ from });
  });

  it('gives two instants to no page that only has ranges, and nothing to a tab without a time', () => {
    carryWindow({ from, to });
    expect(opened({}, { relative: true })).toEqual({});
    carryWindow({ range: '24h' });
    expect(opened({}, { relative: true })).toEqual({ range: '24h' });
    expect(opened({ tab: 'rules' }, { when: (s) => s.tab === 'history' })).toEqual({ tab: 'rules' });
  });

  it('reads nothing from a store that holds something else', () => {
    globalThis.sessionStorage.setItem('as:window', '{');
    expect(carriedWindow()).toBeUndefined();
    globalThis.sessionStorage.setItem('as:window', '{"range":"3d"}');
    expect(carriedWindow()).toBeUndefined();
  });
});

describe('windowLabel', () => {
  const now = Date.parse('2026-12-24T18:00:00Z');

  it('writes a window as short as it stays unambiguous', () => {
    expect(windowLabel(undefined, now)).toBe('Any time');
    expect(windowLabel({ range: '6h' }, now)).toBe('Last 6 hours');
    expect(windowLabel({ from, to }, now)).toBe('14:00 to 14:20');
    expect(windowLabel({ from: '2026-12-23T23:50:00Z', to: '2026-12-24T00:10:30Z' }, now)).toBe(
      '2026-12-23 23:50 to 2026-12-24 00:10:30',
    );
    expect(windowLabel({ from: '2026-12-20T08:00:00Z', to: '2026-12-20T09:00:00Z' }, now)).toBe(
      '2026-12-20 08:00 to 09:00',
    );
    expect(windowLabel({ from }, now)).toBe('Since 14:00');
    expect(windowLabel({ to }, now)).toBe('Before 14:20');
  });
});

describe('parseMoment', () => {
  const now = Date.parse('2026-12-24T18:00:00Z');

  it.each([
    ['2026-12-24 14:00', from],
    ['  2026-12-24 14:00:00 ', from],
    ['14:00', from],
    ['9:05', '2026-12-24T09:05:00.000Z'],
    ['2026-12-24', '2026-12-24T00:00:00.000Z'],
    ['2026-12-24T15:00:00+01:00', from],
    [String(Date.parse(from)), from],
  ])('reads %s', (text, instant) => {
    expect(parseMoment(text, now)).toBe(instant);
  });

  it.each(['', 'yesterday', '2026-13-40 14:00', '2026-12-24 25:00', '14', '2026-12-24 14:00 x y'])(
    'refuses "%s"',
    (text) => {
      expect(parseMoment(text, now)).toBeNull();
    },
  );

  it('reads a wall clock in the display zone', () => {
    setDisplayZone('Asia/Tehran');
    expect(parseMoment('2026-12-24 17:30', now)).toBe(from);
  });
});

it('labels an axis like the narrowest range that is as wide', () => {
  expect(rangeOfWidth(20 * 60_000)).toBe('1h');
  expect(rangeOfWidth(900 * 24 * 3_600_000)).toBe('13mo');
});

it('takes the window out of a search and leaves the rest', () => {
  expect(withoutWindow({ q: 'a', range: '1h', from, to })).toEqual({ q: 'a' });
});
