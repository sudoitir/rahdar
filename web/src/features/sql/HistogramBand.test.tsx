import { describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Notifications } from '@mantine/notifications';

import { setDisplayZone } from '../../kernel/time/timezone.ts';
import { renderWithProviders } from '../../test/render.tsx';

import type { SearchHistogramEvent } from './api.ts';
import { HistogramBand, shapeHistogram, tick } from './HistogramBand.tsx';
import { planOf } from './planFixture.ts';

const FROM = Date.UTC(2026, 11, 19, 10, 0, 0);

const histogram: SearchHistogramEvent = {
  from: FROM,
  to: FROM + 6 * 300_000,
  bucketMs: 300_000,
  series: [
    { clusterId: 'a', counts: [1, 2, 3, 4, 5, 6] },
    { clusterId: 'b', counts: [0, 1, 0, 1, 0, 1] },
    { clusterId: 'c', counts: [9, 9, 9, 9, 9, 9] },
  ],
  other: [0, 0, 1, 0, 0, 0],
};
const names = new Map([
  ['a', 'prod-eu'],
  ['b', 'prod-us'],
  ['c', 'stg-1'],
]);
const QUERY = 'SELECT * FROM orders';

function band() {
  const onQueryChange = vi.fn();
  renderWithProviders(
    <>
      <Notifications />
      <HistogramBand histogram={histogram} names={names} query={QUERY} plan={planOf()} onQueryChange={onQueryChange} />
    </>,
  );
  return { onQueryChange };
}

describe('HistogramBand', () => {
  it('stacks the top four clusters by count and folds the rest into Other', () => {
    const many: SearchHistogramEvent = {
      ...histogram,
      series: ['a', 'b', 'c', 'd', 'e', 'f'].map((id, i) => ({
        clusterId: id,
        counts: [i + 1, i + 1, i + 1, i + 1, i + 1, i + 1],
      })),
    };
    const shaped = shapeHistogram(many, new Map());
    expect(shaped.series.map((s) => s.label)).toEqual(['f', 'e', 'd', 'c', 'Other']);
    expect(shaped.buckets[0]?.other).toBe(3);
  });

  it('renders nothing before the first histogram, so no height is held for it', () => {
    const { container } = renderWithProviders(
      <HistogramBand histogram={null} names={names} query={QUERY} plan={planOf()} onQueryChange={vi.fn()} />,
    );
    expect(container.querySelector('[class*="band"]')).toBeNull();
  });

  it('names every series on a button that hides and shows it', async () => {
    band();
    const key = screen.getByRole('button', { name: 'stg-1' });
    expect(key).toHaveAttribute('aria-pressed', 'true');
    await userEvent.click(key);
    expect(key).toHaveAttribute('aria-pressed', 'false');
  });

  it('swaps the chart for a table of buckets', async () => {
    band();
    await userEvent.click(screen.getByRole('button', { name: 'Show as table' }));
    expect(screen.getByRole('table', { name: 'Matches per time bucket' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Show as chart' }));
    expect(screen.queryByRole('table', { name: 'Matches per time bucket' })).toBeNull();
  });

  it('writes the selected range into the time clause from the keyboard, without running, and Undo restores the text', async () => {
    setDisplayZone('UTC');
    const { onQueryChange } = band();
    const group = screen.getByRole('slider', { name: /Matches over time/ });
    group.focus();
    await userEvent.keyboard('{ArrowRight}{Shift>}{ArrowRight}{ArrowRight}{/Shift}');
    expect(onQueryChange).not.toHaveBeenCalled();
    await userEvent.keyboard('{Enter}');
    expect(onQueryChange).toHaveBeenCalledTimes(1);
    expect(onQueryChange).toHaveBeenCalledWith(
      "SELECT * FROM orders WHERE timestamp BETWEEN '2026-12-19T10:05:00Z' AND '2026-12-19T10:20:00Z'",
    );
    expect(await screen.findByText(/Time set to 19 Dec 10:05 – 10:20 UTC\./)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Undo' }));
    expect(onQueryChange).toHaveBeenLastCalledWith(QUERY);
    expect(onQueryChange).toHaveBeenCalledTimes(2);
  });

  it('clears an unapplied selection with Escape and changes nothing', async () => {
    const { onQueryChange } = band();
    screen.getByRole('slider', { name: /Matches over time/ }).focus();
    await userEvent.keyboard('{Shift>}{ArrowRight}{/Shift}{Escape}{Enter}');
    expect(onQueryChange).not.toHaveBeenCalled();
  });
});

describe('the band when nothing matched', () => {
  it('takes no room, as the grid says it once', () => {
    const empty: SearchHistogramEvent = { ...histogram, series: [{ clusterId: 'a', counts: [0, 0] }], other: [0, 0] };
    const { container } = renderWithProviders(
      <HistogramBand histogram={empty} names={names} query={QUERY} plan={planOf()} onQueryChange={vi.fn()} />,
    );
    expect(container.querySelector('[role="slider"]')).toBeNull();
    expect(screen.queryByText(/No matches/)).toBeNull();
  });
});

describe('the time ticks', () => {
  it('name the year when the window is longer than a year', () => {
    const day = 86_400_000;
    expect(tick(Date.UTC(2026, 0, 1), day, 'utc', 30 * day)).toBe('1 Jan');
    expect(tick(Date.UTC(2026, 0, 1), day, 'utc', 800 * day)).toBe('Jan 2026');
  });
});
