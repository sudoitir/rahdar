import { describe, expect, it } from 'vitest';

import { turns } from './inTurn.ts';

describe('reads that take turns', () => {
  it('run a few at a time, in order, and a failed one gives its turn on', async () => {
    const inTurn = turns(2);
    const started: number[] = [];
    let running = 0;
    let most = 0;
    const read = (n: number) => async () => {
      started.push(n);
      most = Math.max(most, ++running);
      await new Promise((resolve) => setTimeout(resolve, 1));
      running--;
      if (n === 1) throw new Error('refused');
      return n;
    };
    const answers = await Promise.allSettled([1, 2, 3, 4, 5].map((n) => inTurn(read(n))));
    expect(most).toBe(2);
    expect(started).toEqual([1, 2, 3, 4, 5]);
    expect(answers.map((a) => a.status)).toEqual(['rejected', 'fulfilled', 'fulfilled', 'fulfilled', 'fulfilled']);
  });
});
