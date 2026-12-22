import { describe, expect, it } from 'vitest';

import type { MessagePageView } from './api.ts';
import { logSteps, type PartitionBrowse } from './partitionBrowse.ts';

/** A page of 200 of partition 0 of a log that compaction left these offsets of, as the server reads it. */
function read(offsets: number[], browse: PartitionBrowse, end: number): MessagePageView {
  const from = Number(browse.value);
  const data = offsets.filter((o) => o >= from).slice(0, 200);
  return {
    data: data.map((o) => ({ position: String(o), partition: 0 })),
    log: { partition: 0, start: 0, end, next: null },
  } as unknown as MessagePageView;
}

const at = (offset: number): PartitionBrowse => ({ partition: 0, from: 'offset', value: String(offset) });
const back = (offsets: number[], browse: PartitionBrowse, end: number) =>
  logSteps(browse, read(offsets, browse, end), 200).find((s) => /^(Earlier records|Back to offset)/.test(s.label));
const earlier = (offsets: number[], browse: PartitionBrowse, end: number) => back(offsets, browse, end)?.to;

describe('the step back in a log', () => {
  it('crosses the gaps compaction leaves, each time further back, until it has shown the first record', () => {
    const offsets = [0, 5000, 5001];
    const asked = [5000];
    for (let next = earlier(offsets, at(5000), 5002); next; next = earlier(offsets, next, 5002)) {
      expect(Number(next.value)).toBeLessThan(asked.at(-1)!);
      asked.push(Number(next.value));
      expect(asked.length).toBeLessThan(12);
    }
    expect(asked.at(-1)).toBe(0);
  });

  it('is named as a jump where it may cross records, and never as the page before', () => {
    const range = (from: number, to: number) => Array.from({ length: to - from }, (_, i) => from + i);
    const offsets = [...range(0, 4000), ...range(5000, 5400)];
    expect(back(offsets, at(5000), 5400)?.label).toBe('Earlier records');
    // From 4400 the page shows 5000 on: the step back lands on 3200 and 600 records lie between.
    expect(back(offsets, at(4400), 5400)).toMatchObject({
      label: 'Back to offset 3,200',
      name: 'Back to offset 3,200 in partition 0, across a gap in the log',
    });
    expect(back(offsets, at(3200), 5400)).toMatchObject({ label: 'Earlier records', to: { value: '3000' } });
  });

  it('goes back by a page where the log has no gap, so that no record is passed over', () => {
    const dense = Array.from({ length: 1000 }, (_, i) => i);
    expect(earlier(dense, at(600), 1000)?.value).toBe('400');
    expect(earlier(dense, at(100), 1000)?.value).toBe('0');
    expect(earlier(dense, at(0), 1000)).toBeUndefined();
  });
});
