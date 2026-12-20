import { describe, expect, it } from 'vitest';

import { actionWords, change, count, exact, measure, measureWords, notReported, rate, signed } from './figures.ts';

describe('the Dashboard figures', () => {
  it('does not say Estimate twice when the reason already starts with it', () => {
    expect(measure({ value: 9, accuracy: 'ESTIMATE', reason: 'Estimated from 6 subscriptions.' }).note).toBe(
      'Estimated from 6 subscriptions.',
    );
  });

  it('reads a figure the system does not report as that fact, and any other unknown as Unavailable', () => {
    expect(measureWords({ value: null, accuracy: 'UNAVAILABLE', reason: 'Not reported by Kafka.' }).text).toBe(
      'Not reported by Kafka',
    );
    expect(measureWords({ value: null, accuracy: 'UNAVAILABLE', reason: 'The cluster did not answer.' }).text).toBe(
      'Unavailable',
    );
    expect(measureWords({ value: 12, accuracy: 'EXACT' }).text).toBe('12');
  });

  it('writes a count in full below 100,000 and compact from there', () => {
    expect(count(0)).toBe('0');
    expect(count(99_999)).toBe(exact(99_999));
    expect(count(99_999)).not.toMatch(/[KM]/i);
    expect(count(120_000)).toMatch(/K/i);
    expect(count(1_200_000)).toMatch(/M/i);
    expect(exact(1_200_000)).toMatch(/1.200.000|1,200,000|1 200 000/);
  });

  it('writes a rate with its unit', () => {
    expect(rate(12.34)).toBe('12.3 msg/s');
  });

  it('marks an estimate and gives its reason', () => {
    const m = measure({ value: 1_204, accuracy: 'ESTIMATE', reason: 'Kafka lag from committed offsets' });
    expect(m.text).toBe('≈ 1,204');
    expect(m.note).toBe('Estimate: Kafka lag from committed offsets');
  });

  it('reads an exact measure plainly', () => {
    expect(measure({ value: 7, accuracy: 'EXACT' })).toEqual({ text: '7', accuracy: 'EXACT' });
  });

  it('says Unavailable, never 0, for an unreadable measure, with or without a value', () => {
    expect(measure({ accuracy: 'UNAVAILABLE', reason: 'No broker answers' })).toEqual({
      text: 'Unavailable',
      note: 'No broker answers',
      accuracy: 'UNAVAILABLE',
    });
    expect(measure({ value: null, accuracy: 'EXACT' }).text).toBe('Unavailable');
  });

  it('names the change and calls a tiny one unchanged', () => {
    expect(change(0.18)).toBe('up 18%');
    expect(change(-0.034)).toBe('down 3%');
    expect(change(0.004)).toBe('unchanged');
    expect(change(Number.NaN)).toBe('unchanged');
  });

  it('signs a delta', () => {
    expect(signed(310)).toBe('+310');
    expect(signed(-4_200)).toBe('−4,200');
    expect(signed(0)).toBe('0');
  });

  it('words a figure a system does not report', () => {
    expect(notReported('Kafka')).toBe('Not reported by Kafka');
  });

  it('reads an audited action as words, whatever form it was recorded in', () => {
    expect(actionWords('MOVE_MESSAGES')).toBe('Move messages');
    expect(actionWords('message.transfer.in')).toBe('Message transfer in');
    expect(actionWords('Purged')).toBe('Purged');
  });
});
