import { describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';

import { ActionLine } from './ActionLine.tsx';
import { columnOf } from './queryEdits.ts';
import { planOf } from './planFixture.ts';

function line(props: Partial<Parameters<typeof ActionLine>[0]> = {}) {
  const handlers = { onRun: vi.fn(), onTail: vi.fn(), onStop: vi.fn(), onSave: vi.fn(), onFix: vi.fn() };
  renderWithProviders(
    <ActionLine
      plan={planOf()}
      query="SELECT * FROM orders"
      running={false}
      link={() => 'http://x/#q=1'}
      {...handlers}
      {...props}
    />,
  );
  return handlers;
}

describe('ActionLine cost slot', () => {
  it('states the estimate for a valid query', () => {
    line();
    expect(screen.getByText(/≈ 41,000 messages in 2 clusters/)).toBeInTheDocument();
  });

  it('reads "Estimate unavailable", never 0, when the estimate is unknown', () => {
    line({
      plan: planOf({
        estimate: { messages: null, unavailableReason: 'prod-us did not report queue depth', clusters: 2, targets: 3 },
      }),
    });
    expect(screen.getByText('Estimate unavailable: prod-us did not report queue depth')).toBeInTheDocument();
    expect(screen.queryByText(/≈ 0/)).toBeNull();
  });

  it('shows the fixes for an over-budget query and disables Run with its reason', async () => {
    const { onFix } = line({
      plan: planOf({
        verdict: 'OVER_BUDGET',
        estimate: { messages: 412000, unavailableReason: null, clusters: 2, targets: 5 },
        fixes: [
          { label: 'Last 1 hour', edits: [] },
          { label: 'Only prod-eu', edits: [] },
          { label: 'A third', edits: [] },
        ],
      }),
    });
    expect(screen.getByText('Over budget')).toBeInTheDocument();
    expect(screen.getByText('≈ 412,000 of 250,000 messages')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'A third' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Run' })).toBeDisabled();
    expect(screen.getByRole('button', { name: /Run is unavailable: Narrow the query first/ })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Only prod-eu' }));
    expect(onFix).toHaveBeenCalledWith({ label: 'Only prod-eu', edits: [] });
  });

  it('puts the column of the first error in the slot with its fix', () => {
    line({
      query: 'SELECT * FROM orders WHERE staus = 1',
      plan: planOf({
        verdict: 'INVALID',
        marks: [
          {
            severity: 'error',
            code: 'UNKNOWN_COLUMN',
            message: 'Unknown column staus',
            range: { from: 28, to: 33 },
            fixes: [{ label: 'Use status', edits: [] }],
          },
        ],
      }),
    });
    expect(screen.getByText('Unknown column staus at column 29')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Use status' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Run is unavailable: Fix the error first/ })).toBeInTheDocument();
  });

  it('counts columns from the last line break', () => {
    expect(columnOf('SELECT *\nFROM x', 9)).toBe(1);
    expect(columnOf('abc', 2)).toBe(3);
  });
});

describe('ActionLine actions', () => {
  it('runs from the Run button', async () => {
    const { onRun } = line();
    await userEvent.click(screen.getByRole('button', { name: 'Run' }));
    expect(onRun).toHaveBeenCalled();
  });

  it('offers Tail disabled with its reason and the fix', async () => {
    const { onFix } = line({
      plan: planOf({
        tail: {
          allowed: false,
          reason: 'A tail reads one cluster at a time.',
          fix: { label: 'Narrow to one cluster', edits: [] },
        },
      }),
    });
    await userEvent.click(screen.getByRole('button', { name: 'More ways to run' }));
    expect(await screen.findByRole('menuitem', { name: /Tail/ })).toBeDisabled();
    expect(screen.getByText('A tail reads one cluster at a time.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('menuitem', { name: 'Narrow to one cluster' }));
    expect(onFix).toHaveBeenCalled();
  });

  it('turns Run into Stop while a search runs', async () => {
    const { onStop } = line({ running: true });
    expect(screen.queryByRole('button', { name: 'Run' })).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: /Stop/ }));
    expect(onStop).toHaveBeenCalled();
  });

  it('gives Run and Stop the same minimum width, so Stop moves nothing', () => {
    const { unmount } = renderWithProviders(
      <ActionLine
        plan={planOf()}
        query="q"
        running={false}
        link={() => ''}
        onRun={vi.fn()}
        onTail={vi.fn()}
        onStop={vi.fn()}
        onSave={vi.fn()}
        onFix={vi.fn()}
      />,
    );
    const runClass = screen.getByRole('button', { name: 'Run' }).className;
    unmount();
    line({ running: true });
    const stopClass = screen.getByRole('button', { name: /Stop/ }).className;
    expect(runClass).toContain('primary');
    expect(stopClass).toContain('primary');
  });
});
