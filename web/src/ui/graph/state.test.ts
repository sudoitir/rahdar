import { describe, expect, it } from 'vitest';

import { countsOf, countWords, stateKindOf } from './state.ts';

describe('stateKindOf', () => {
  it('takes the server mark when there is one', () => {
    expect(stateKindOf({ mark: 'split', tone: 'danger' })).toBe('split');
    expect(stateKindOf({ mark: 'live', tone: 'warn' })).toBe('live');
  });

  it('reads a node with no mark from its tone', () => {
    expect(stateKindOf({ mark: null, tone: 'ok' })).toBe('live');
    expect(stateKindOf({ mark: null, tone: 'warn' })).toBe('behind');
    expect(stateKindOf({ mark: null, tone: 'danger' })).toBe('down');
    expect(stateKindOf({ mark: null, tone: 'unknown' })).toBe('unknown');
  });
});

describe('countWords', () => {
  const nodes = (n: number, tone: 'ok' | 'warn' | 'danger') => Array.from({ length: n }, () => ({ mark: null, tone }));

  it('says "N of N serving" when every node serves', () => {
    expect(countWords(countsOf(nodes(20, 'ok')))).toBe('20 of 20 serving');
  });

  it('lists each state that is present, in a fixed order', () => {
    expect(countWords(countsOf([...nodes(18, 'ok'), ...nodes(1, 'danger'), ...nodes(1, 'warn')]))).toBe(
      '18 serving, 1 out of sync, 1 down',
    );
  });
});
