import { afterEach, describe, expect, it } from 'vitest';

import { setDisplayZone } from '../../kernel/time/timezone.ts';
import { hold } from './fixtures.ts';
import {
  axisOf,
  dayEnd,
  dayOf,
  dayStart,
  everyMonth,
  exactText,
  holdSearch,
  keeps,
  keptFor,
  shortReason,
  whatText,
  whenText,
} from './holds.ts';

afterEach(() => setDisplayZone('auto'));

const event = {
  ts: '2026-06-01T00:00:00.000001Z',
  username: 'alice',
  action: 'PURGE_QUEUE',
  targetType: 'QUEUE',
  targetName: 'DLQ',
};

describe('whether a hold keeps an event', () => {
  it('compares both ends to the microsecond, and includes them', () => {
    expect(keeps({ from: '2026-06-01T00:00:00.000001Z' }, event, 'c1')).toBe(true);
    expect(keeps({ from: '2026-06-01T00:00:00.000002Z' }, event, 'c1')).toBe(false);
    expect(keeps({ to: '2026-06-01T00:00:00.000001Z' }, event, 'c1')).toBe(true);
    expect(keeps({ to: '2026-06-01T00:00:00Z' }, event, 'c1')).toBe(false);
  });

  it('takes a person with their API tokens, and nobody whose name starts alike', () => {
    expect(keeps({ username: 'alice' }, { ...event, username: 'alice [token: ci]' }, 'c1')).toBe(true);
    expect(keeps({ username: 'alice' }, { ...event, username: 'alicent' }, 'c1')).toBe(false);
    expect(keeps({ username: 'alice' }, { ...event, username: null }, 'c1')).toBe(false);
  });

  it('needs everything that is set to match', () => {
    expect(keeps({ clusterId: 'c1', action: 'PURGE_QUEUE', targetType: 'QUEUE', targetName: 'DLQ' }, event, 'c1')).toBe(
      true,
    );
    expect(keeps({ clusterId: 'c2' }, event, 'c1')).toBe(false);
    expect(keeps({ targetName: 'DLQ ' }, event, 'c1')).toBe(false);
  });
});

describe('days', () => {
  it('are whole days of the display zone, with their last microsecond', () => {
    setDisplayZone('Asia/Tehran');
    expect(dayStart('2026-06-01')).toBe('2026-05-31T20:30:00.000Z');
    expect(dayEnd('2026-08-31')).toBe('2026-08-31T20:29:59.999999Z');
    expect(dayOf('2026-05-31T20:30:00Z')).toBe('2026-06-01');
  });

  it('are as long as the day is when the clocks change', () => {
    setDisplayZone('Europe/Berlin');
    expect(dayStart('2026-10-25')).toBe('2026-10-24T22:00:00.000Z');
    expect(dayEnd('2026-10-25')).toBe('2026-10-25T22:59:59.999999Z');
  });

  it('read as days where they are whole, and to the minute in another zone', () => {
    setDisplayZone('UTC');
    const records = { from: '2026-06-01T00:00:00Z', to: '2026-08-31T23:59:59.999999Z' };
    expect(whenText(records)).toBe('2026-06-01 to 2026-08-31');
    expect(exactText(records)).toBe('From 2026-06-01 00:00:00Z to 2026-08-31 23:59:59Z');
    setDisplayZone('Asia/Tehran');
    expect(whenText(records)).toBe('2026-06-01 03:30 to 2026-09-01 03:29');
  });

  it('say that a hold without an end keeps what is to come', () => {
    setDisplayZone('UTC');
    expect(whenText({ from: '2026-06-01T00:00:00Z' })).toBe('since 2026-06-01, and all to come');
    expect(whenText({})).toBe('of any time, and all to come');
  });
});

it('says what a hold covers', () => {
  expect(whatText({ from: '2026-06-01T00:00:00Z' })).toBe('Every record');
  expect(whatText({ username: 'alice', clusterId: 'c1' }, 'eu-west')).toBe('Everything by alice in eu-west');
  expect(whatText({ action: 'PURGE_QUEUE', targetType: 'QUEUE', targetName: 'DLQ' })).toBe('PURGE_QUEUE on QUEUE DLQ');
});

it('shortens a reason at a word and leaves a short one alone', () => {
  expect(shortReason(' Case 7\nAnd more')).toBe('Case 7');
  expect(shortReason('one two three four', 10)).toBe('one two…');
});

it('reads a retention', () => {
  expect(keptFor({ retention: '90d', cutoff: 'x' })).toBe('90 days');
  expect(keptFor({ retention: '1d', cutoff: 'x' })).toBe('1 day');
  expect(keptFor({ retention: 'P90D', cutoff: 'x' })).toBe('P90D');
  expect(keptFor({ retention: 'forever', cutoff: null })).toBeUndefined();
});

it('fills the months between the first and the last', () => {
  expect(
    everyMonth([{ month: '2025-11' }, { month: '2026-01' }]).map(({ month, found }) => [month, Boolean(found)]),
  ).toEqual([
    ['2025-11', true],
    ['2025-12', false],
    ['2026-01', true],
  ]);
});

it('puts every hold and the retention on one axis that ends a little past now', () => {
  const now = Date.parse('2026-12-18T00:00:00Z');
  const axis = axisOf([hold()], now, '2026-01-01T00:00:00Z');
  expect(axis.at(Date.parse('2026-01-01T00:00:00Z'))).toBeGreaterThan(0);
  expect(axis.at(now)).toBeLessThan(100);
  expect(axis.at(Date.parse('2030-01-01T00:00:00Z'))).toBe(100);
});

it('takes only criteria from an address', () => {
  expect(
    holdSearch({ user: 'alice', from: 'yesterday', to: '2026-06-01T00:00:00Z', outcome: 'FAILURE', action: 3 }),
  ).toEqual({
    user: 'alice',
    to: '2026-06-01T00:00:00Z',
  });
});
