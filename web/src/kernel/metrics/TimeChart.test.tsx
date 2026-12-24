import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { setDisplayZone } from '../time/timezone.ts';
import { ChartCursorContext, chartCursor } from './chartCursor.ts';
import { TimeChart } from './TimeChart.tsx';

const MINUTE = 60_000;
const START = Date.UTC(2026, 0, 1, 14, 0);
const at = (minutes: number) => START + minutes * MINUTE;

async function chart(values: (number | null)[], more: Partial<Parameters<typeof TimeChart>[0]> = {}) {
  const rendered = renderWithProviders(
    <TimeChart
      label="Messages a second"
      times={values.map((_, i) => at(i))}
      series={[{ key: 'in', label: 'In', values, weight: 'strong' }]}
      format={String}
      height={200}
      {...more}
    />,
  );
  // It is drawn once its place has been measured.
  await screen.findByRole('img', { name: 'Messages a second' });
  return rendered;
}

describe('TimeChart', () => {
  beforeEach(() => setDisplayZone('UTC'));

  it('says where there are no samples: between two samples, before the first and after the last', async () => {
    await chart([null, null, 4, 5, null, null, 6, null, null, null]);
    expect(screen.getAllByText('no samples')).toHaveLength(3);
  });

  it('says so when nothing was sampled at all', () => {
    renderWithProviders(
      <TimeChart
        label="Messages a second"
        times={[at(0), at(1)]}
        series={[{ key: 'in', label: 'In', values: [null, null], weight: 'strong' }]}
        format={String}
        height={200}
      />,
    );
    expect(screen.getByText('No samples')).toBeInTheDocument();
  });

  it('does not call the newest bucket, which is still filling, a gap', async () => {
    await chart([4, 5, 6, null]);
    expect(screen.queryByText('no samples')).not.toBeInTheDocument();
  });

  it('gives no figure for now when the samples ended before the window did', async () => {
    const { container } = await chart([4, 5, 77, null, null, null]);
    const names = [...container.querySelectorAll('text')].map((text) => text.textContent);
    expect(names).toContain('In ');
    expect(names).not.toContain('In 77');
  });

  it('gives no figure for now for the one of two series that stopped', async () => {
    const { container } = await chart([], {
      times: [0, 1, 2, 3, 4].map(at),
      series: [
        { key: 'in', label: 'In', values: [1, 1, 1, 1, 8], weight: 'quiet' },
        { key: 'out', label: 'Out', values: [1, 77, null, null, null], weight: 'strong' },
      ],
    });
    const names = [...container.querySelectorAll('text')].map((text) => text.textContent);
    expect(names).toContain('In 8');
    expect(names).not.toContain('Out 77');
  });

  it('counts in whole numbers, over averages too', async () => {
    const { container } = await chart([1, 0.5, 0], { integral: true, format: (v) => String(Math.round(v)) });
    const figures = [...container.querySelectorAll('text')].map((t) => t.textContent).filter((t) => /^\d+$/.test(t));
    expect(new Set(figures).size).toBe(figures.length);
  });

  it('draws a sample that stands alone between two gaps', async () => {
    const { container } = await chart([4, null, 9, null, 5, 6]);
    const line = container.querySelector('path[data-weight="strong"]')?.getAttribute('d') ?? '';
    expect(line.match(/h0/g)).toHaveLength(2);
  });

  it('fills what came in and did not go out only where both were sampled', async () => {
    const { container } = await chart([], {
      times: [0, 1, 2, 3, 4].map(at),
      series: [
        { key: 'in', label: 'In', values: [9, 9, null, 9, 9], weight: 'quiet' },
        { key: 'out', label: 'Out', values: [9, 5, 5, 5, 5], weight: 'strong' },
      ],
      between: true,
      mark: { at: at(1) },
    });
    const patches = [...container.querySelectorAll('g[clip-path] > path:not([data-weight])')];
    expect(patches.at(-1)?.getAttribute('d')?.match(/Z/g)).toHaveLength(2);
  });

  it('keeps the words at a mark whole near either edge of the chart', async () => {
    // The chart is 1000 px wide here: 40 of axis at the start, 80 of names at the end.
    const words = 'artemis-secondary-backup found not answering';
    const place = async (minutes: number) => {
      const { unmount } = await chart(
        Array.from({ length: 61 }, () => 5),
        { mark: { at: at(minutes), label: words } },
      );
      const text = screen.getByText(words);
      const [x, side] = [Number(text.getAttribute('x')), text.getAttribute('text-anchor')];
      unmount();
      return side === 'end' ? [x - words.length * 6.2, x] : [x, x + words.length * 6.2];
    };
    for (const minutes of [1, 10, 30, 59]) {
      const [start, end] = await place(minutes);
      expect(start).toBeGreaterThanOrEqual(0);
      expect(end).toBeLessThanOrEqual(1000);
    }
  });

  /** The moments written under the plot, without the zone after them. */
  const axis = (container: HTMLElement) =>
    [...container.querySelectorAll('text[text-anchor="middle"]')]
      .map((text) => text.textContent)
      .filter((text) => text !== 'no samples');
  const span = (from: number, to: number) => ({ window: [from, to] as const });
  const HOUR = 60 * MINUTE;

  it('writes the day, not the time, at each step of a week', async () => {
    const { container } = await chart([1, 2], span(START, START + 7 * 24 * HOUR));
    expect(axis(container)).toEqual(['2 Jan', '3 Jan', '4 Jan', '5 Jan', '6 Jan', '7 Jan', '8 Jan']);
  });

  it('writes the date where the day changes inside a day of hours', async () => {
    const { container } = await chart([1, 2], span(START, START + 24 * HOUR));
    expect(axis(container)).toEqual(expect.arrayContaining(['18:00', '2 Jan', '06:00']));
    expect(axis(container)).not.toContain('00:00');
  });

  it('steps from local midnight in the zone it writes, half an hour or a changed clock apart', async () => {
    setDisplayZone('Asia/Tehran');
    const day = await chart([1, 2], span(START, START + 24 * HOUR));
    expect(axis(day.container).filter((text) => !/^(\d\d:00|2 Jan)$/.test(text))).toEqual([]);
    day.unmount();

    // The clocks of Berlin go forward on 29 March 2026.
    setDisplayZone('Europe/Berlin');
    const from = Date.UTC(2026, 2, 27, 12);
    const { container } = await chart([1, 2], span(from, from + 5 * 24 * HOUR));
    expect(axis(container)).toEqual(['28 Mar', '29 Mar', '30 Mar', '31 Mar', '1 Apr']);
    const xs = [...container.querySelectorAll('text[text-anchor="middle"]')].map((t) => Number(t.getAttribute('x')));
    // That day is an hour shorter, so the step after it is too.
    expect((xs[2] - xs[1]) / (xs[1] - xs[0])).toBeCloseTo(23 / 24, 2);
  });

  it('says "no samples" only in a gap wide enough for the words, and hatches every gap', async () => {
    // 60 buckets over about 880 px: one missing bucket is about 30 px wide, five are about 90.
    const values = Array.from({ length: 60 }, (_, i) => ([10, 13, 16, 40, 41, 42, 43, 44].includes(i) ? null : 5));
    const { container } = await chart(values);
    expect(screen.getAllByText('no samples')).toHaveLength(1);
    expect(container.querySelectorAll('rect[fill^="url("]')).toHaveLength(4);
  });

  it('reads the values of a moment to the keyboard, one sample at a time', async () => {
    const user = userEvent.setup();
    await chart([4, null, 6]);
    await user.tab();
    expect(screen.getByRole('img', { name: 'Messages a second' })).toHaveFocus();
    await user.keyboard('{End}');
    expect(screen.getByText('14:02')).toBeInTheDocument();
    await user.keyboard('{ArrowLeft}');
    expect(screen.getByText('14:01')).toBeInTheDocument();
    expect(screen.getByText('no sample')).toBeInTheDocument();
    await user.keyboard('{Escape}');
    expect(screen.queryByText('14:01')).not.toBeInTheDocument();
  });

  it('draws a limit the values come near, and leaves out one that would flatten them', async () => {
    await chart([4, 5, 6], {
      limits: [
        { at: 8, tone: 'warning', label: 'Warning 8' },
        { at: 900, tone: 'danger', label: 'Critical 900' },
      ],
    });
    expect(screen.getByText('Warning 8')).toBeInTheDocument();
    expect(screen.queryByText('Critical 900')).not.toBeInTheDocument();
  });

  it('is only its line when it is bare', async () => {
    const { container } = await chart([4, 5, 6], { bare: true, limits: [{ at: 5, tone: 'warning', label: 'Warn' }] });
    expect([...container.querySelectorAll('svg text')].map((t) => t.textContent).join('')).toBe('');
    expect(container.querySelector('path[data-weight="strong"]')).toBeInTheDocument();
  });

  it('asks for a stretch chosen with Shift, the arrows and Enter', async () => {
    const user = userEvent.setup();
    const onWindow = vi.fn();
    await chart([4, 5, 6, 7], { onWindow });
    await user.tab();
    await user.keyboard('{End}{Shift>}{ArrowLeft}{ArrowLeft}{/Shift}{Enter}');
    expect(onWindow).toHaveBeenCalledExactlyOnceWith(at(1), at(3));
  });

  it('marks the moment another chart is read at, and leaves the reading to that one', async () => {
    const user = userEvent.setup();
    const one = (label: string) => (
      <TimeChart
        label={label}
        times={[at(0), at(1), at(2)]}
        series={[{ key: 'in', label: '', values: [4, 5, 6], weight: 'strong' }]}
        format={String}
        height={200}
      />
    );
    renderWithProviders(
      <ChartCursorContext value={chartCursor()}>
        {one('First')}
        {one('Second')}
      </ChartCursorContext>,
    );
    const second = await screen.findByRole('img', { name: 'Second' });
    await user.tab();
    await user.keyboard('{Home}');
    expect(second.querySelectorAll('circle')).toHaveLength(1);
    expect(screen.getAllByText('14:00', { selector: 'b' })).toHaveLength(1);
  });

  describe('what happened in its time', () => {
    const alert = (minutes: number, label: string, more: object = {}) => ({
      key: label,
      at: at(minutes),
      kind: 'alert' as const,
      tone: 'danger' as const,
      label,
      ...more,
    });

    it('is told with the values of its moment, and Enter opens it', async () => {
      const open = vi.fn();
      await chart([1, 2, 3, 4], { moments: [alert(1, 'Backlog too deep', { open })] });
      await userEvent.tab();
      await userEvent.keyboard('{Home}');
      expect(screen.queryByText('Backlog too deep')).not.toBeInTheDocument();
      await userEvent.keyboard('{ArrowRight}');
      expect(screen.getByText('Backlog too deep')).toBeInTheDocument();
      await userEvent.keyboard('{Enter}');
      expect(open).toHaveBeenCalledOnce();
    });

    it('is not drawn outside the axis, and what falls together is one mark', async () => {
      const { container } = await chart([1, 2, 3, 4], {
        moments: [alert(-5, 'Before'), alert(2, 'One'), alert(2, 'Two'), { ...alert(2, 'Purge'), kind: 'change' }],
      });
      expect(container.querySelectorAll('g[data-moment="alert"]')).toHaveLength(1);
      expect(container.querySelectorAll('g[data-moment="change"]')).toHaveLength(1);
    });

    it('is told a few at a time, with how many there are more', async () => {
      await chart([1, 2, 3, 4], { moments: ['a', 'b', 'c', 'd', 'e', 'f'].map((name) => alert(3, `Rule ${name}`)) });
      await userEvent.tab();
      await userEvent.keyboard('{End}');
      expect(screen.getAllByText(/^Rule /)).toHaveLength(4);
      expect(screen.getByText('and 2 more')).toBeInTheDocument();
    });
  });
});
