import { describe, expect, it } from 'vitest';

import { check, chain, entryTime, broken, HEAD_HASH, running } from './fixtures.ts';
import { headLine, readHeads } from './checks.ts';
import { timedEntries, timelineOf } from './timeline.ts';

const now = Date.parse('2026-12-18T14:07:20Z');
const retention = {
  retention: '90d',
  cutoff: '2026-09-19T14:07:20Z',
  nextPurgeAt: null,
  lastPurgeAt: null,
  lastPurgeError: null,
};

const drawn = (over: Partial<Parameters<typeof timelineOf>[0]> = {}) => {
  const world = { chain: chain(), check: check(1), now, ...over };
  const entries = timedEntries(world.chain, world.check, world.running);
  const times = new Map(entries.map((entry) => [entry, Date.parse(entryTime(entry))]));
  return timelineOf({ times, ...world });
};

describe('the trail in time', () => {
  it('is not drawn before the time of its ends is known', () => {
    expect(drawn({ times: new Map() })).toBeNull();
    expect(drawn({ chain: chain({ headEntry: 0 }) })).toBeNull();
  });

  it('checks nothing before the oldest entry, and nothing after the last one checked', () => {
    const line = drawn()!;
    expect(line.checked!.from).toBeCloseTo(line.unproven);
    expect(line.checked!.to).toBeLessThan(line.chained.to);
    expect(line.records).toBeNull();
  });

  it('leaves out what was checked once and is gone since', () => {
    const line = drawn({ check: check(1, { entries: { from: 100, to: 45_020 } }) })!;
    expect(line.checked!.from).toBeCloseTo(line.unproven);
    expect(drawn({ check: check(1, { entries: { from: 100, to: 9_000 } }) })!.checked).toBeNull();
  });

  it('puts a finding where its entry is', () => {
    const line = drawn({ check: broken() })!;
    expect(line.finding).toBeGreaterThan(line.checked!.from);
    expect(line.finding).toBeLessThan(line.checked!.to);
  });

  it('draws a running check as far as it is', () => {
    const line = drawn({ running: running({ entries: { checked: 18_090, head: 48_211 } }) })!;
    const share = (line.running!.to - line.running!.from) / (line.chained.to - line.chained.from);
    expect(share).toBeCloseTo(0.5, 1);
  });

  it('shows holds that go back further, and joins those that overlap', () => {
    const held = (from: string, to: string | null) => ({ records: { from, to } }) as never;
    const line = drawn({
      retention,
      holds: [
        held('2026-08-20T00:00:00Z', '2026-09-10T00:00:00Z'),
        held('2026-09-01T00:00:00Z', '2026-09-12T00:00:00Z'),
        held('2010-01-01T00:00:00Z', '2010-02-01T00:00:00Z'),
      ],
    })!;
    expect(line.held).toHaveLength(1);
    expect(line.held[0].to).toBeLessThan(line.unproven);
    expect(line.held[0].from).toBeGreaterThan(0);
  });
});

describe('a saved head', () => {
  it('is read as it was copied, also with a date behind it', () => {
    const line = headLine({ headEntry: 48_211, headHash: HEAD_HASH });
    const heads = [{ entry: 48_211, hash: HEAD_HASH }];
    expect(readHeads(line)).toEqual({ heads });
    expect(readHeads(`\n#48,211: ${HEAD_HASH.toUpperCase()} 2026-12-18\n`)).toEqual({ heads });
  });

  it.each(['', 'abc', `0 ${HEAD_HASH}`, `1 ${HEAD_HASH.slice(1)}`, `1.5 ${HEAD_HASH}`])('refuses %j', (text) => {
    expect(readHeads(text).problem).toBeTruthy();
  });
});
