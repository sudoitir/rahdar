import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import type { EstateRate } from './api.ts';
import { RateSparkline, rateDescription, rateSeries } from './RateSparkline.tsx';

const T0 = Date.parse('2026-01-01T10:00:00Z');
const at = (minutes: number) => new Date(T0 + minutes * 60_000).toISOString();
const rate = (over: Partial<EstateRate> = {}): EstateRate => ({
  state: 'OK',
  reason: null,
  windowSeconds: 3600,
  stepSeconds: 300,
  points: [],
  ...over,
});

describe('the rate series', () => {
  it('leaves a gap for a missing bucket, never a zero', () => {
    const series = rateSeries(
      rate({
        points: [
          { ts: at(0), value: 4 },
          { ts: at(5), value: 5 },
          { ts: at(25), value: 9 },
        ],
      }),
    );
    expect(series).toHaveLength(12);
    expect(series.slice(-6)).toEqual([4, 5, null, null, null, 9]);
    expect(series).not.toContain(0);
  });

  it('describes the last value and the trend in words', () => {
    expect(rateDescription([1, null, 7])).toBe(
      'Messages added over the last hour: latest 7, rising, with 1 interval not sampled',
    );
    expect(rateDescription([7, 3])).toBe('Messages added over the last hour: latest 3, falling');
    expect(rateDescription([3, 3])).toBe('Messages added over the last hour: latest 3, steady');
  });
});

describe('the rate sparkline', () => {
  it('says there are not enough samples with fewer than two', () => {
    renderWithProviders(<RateSparkline rate={rate({ state: 'INSUFFICIENT', points: [{ ts: at(0), value: 1 }] })} />);
    expect(screen.getByText('Not enough samples')).toBeInTheDocument();
  });

  it('is withheld, with its reason, from a caller who may not read every subscription', () => {
    renderWithProviders(
      <RateSparkline rate={rate({ state: 'RESTRICTED', reason: 'You may read 2 of 5 subscriptions.' })} />,
    );
    expect(screen.getByText('Withheld: You may read 2 of 5 subscriptions.')).toBeInTheDocument();
  });

  it('says why a rate is unavailable', () => {
    renderWithProviders(<RateSparkline rate={rate({ state: 'UNAVAILABLE', reason: 'Never sampled.' })} />);
    expect(screen.getByText('Unavailable: Never sampled.')).toBeInTheDocument();
  });

  it('draws an image named by its last value and trend', () => {
    renderWithProviders(
      <RateSparkline
        rate={rate({
          points: [
            { ts: at(0), value: 2 },
            { ts: at(5), value: 8 },
          ],
        })}
      />,
    );
    const chart = screen.getByRole('img', { name: /latest 8, rising/ });
    // The box the chart fills: 96 by 24 px, one line of a table row.
    expect(chart).toHaveStyle({ width: '96px', height: '24px' });
  });
});
