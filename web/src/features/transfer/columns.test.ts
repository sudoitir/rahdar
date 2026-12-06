import { describe, expect, it } from 'vitest';

import { transferColumns } from './columns.ts';
import { logRun, run } from './fixtures.ts';
import { logStateWords } from './words.ts';

const columns = transferColumns({
  clusterId: 'c1',
  clusterName: (id) => (id === 'c2' ? 'dr-site' : id),
  zone: 'UTC',
});
const column = (id: string) => {
  const found = columns.find((c) => c.id === id);
  if (!found) throw new Error(id);
  return found;
};

describe('the transfers grid columns', () => {
  it("names a relay run's ends by subscription and node, and the other cluster when it is another", () => {
    const r = run();
    expect(column('from').accessor(r)).toBe('orders on node-a');
    expect(column('to').accessor(r)).toBe('orders on node-a (dr-site)');
    expect(column('mode').accessor(r)).toBe('Move');
    expect(column('delivered').accessor(run({ delivered: 5 }))).toBe(5);
  });

  it("names a log run's topics, and a re-drive's target as each record's origin", () => {
    const l = logRun();
    expect(column('from').accessor(l)).toMatch(/^\S+/);
    const redrive = logRun({ purpose: 'REDRIVE', target: { ...l.target, topic: null } });
    expect(column('to').accessor(redrive)).toContain("each record's origin topic");
    expect(column('delivered').accessor(logRun({ copied: 420 }))).toBe(420);
  });
});

describe('logStateWords', () => {
  it.each([
    ['PREVIEWED', 'Previewed, never started', undefined],
    ['RUNNING', 'Running', undefined],
    ['PARTIAL', 'Partial: some selected records were gone before they were read', 'warning'],
    ['INTERRUPTED', 'Interrupted: a broker or Rahdar stopped while it ran', 'danger'],
    ['STOPPED', 'Stopped', 'warning'],
    ['DONE', 'Done', undefined],
    ['FAILED', 'Failed', 'danger'],
  ] as const)('says %s in words', (state, text, tone) => {
    expect(logStateWords(state)).toEqual({ text, tone });
  });
});
