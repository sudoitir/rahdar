import { describe, expect, it } from 'vitest';

import { fillOf, overflows, roadsOf } from './scale.ts';

describe('the scale of the lanes', () => {
  it('gives every power of ten the same step, so 10, 1,000 and 100,000 stand evenly apart', () => {
    expect(fillOf(10)).toBeCloseTo(1 / 6);
    expect(fillOf(1_000)).toBeCloseTo(3 / 6);
    expect(fillOf(100_000)).toBeCloseTo(5 / 6);
  });

  it('draws one message as a mark and none as nothing', () => {
    expect(fillOf(0)).toBe(0);
    expect(fillOf(1)).toBeGreaterThan(0);
  });

  it('is full at a million, and says when there is more', () => {
    expect(fillOf(5_000_000)).toBe(1);
    expect(overflows(1_000_000)).toBe(false);
    expect(overflows(1_000_001)).toBe(true);
  });

  it('keeps the two roads in proportion to each other', () => {
    const { arriving, leaving } = roadsOf(90, 30);
    expect(leaving / arriving).toBeCloseTo(1 / 3);
  });
});
