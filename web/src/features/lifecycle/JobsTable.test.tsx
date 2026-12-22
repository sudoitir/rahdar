import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { accessFor } from '../../test/accessSummary.ts';
import { server } from '../../test/setup.ts';
import { JobsTable } from './JobsTable.tsx';
import { jobName, untilLimit } from './words.ts';

const job = (over: Record<string, unknown> = {}) => ({
  id: 'housekeeping',
  featureId: 'lifecycle',
  scope: 'INSTALLATION',
  lastEnd: '2026-09-30T03:31:00Z',
  lastOutcome: 'SUCCEEDED',
  runs: 1,
  failures: 0,
  timeouts: 0,
  lockLost: 0,
  overruns: 0,
  degraded: false,
  ...over,
});

function serve(permissions: string[], jobs: unknown[], runs: unknown[] = []) {
  server.use(
    http.get('*/api/v1/me/access', () =>
      HttpResponse.json(accessFor([{ scopeType: 'GLOBAL', scopeId: null, permissions }])),
    ),
    http.get('*/api/v1/system/jobs', () => HttpResponse.json({ data: jobs, page: 0, size: 500, total: jobs.length })),
    http.get('*/api/v1/system/jobs/:id/runs', () => HttpResponse.json({ runs })),
  );
}

describe('JobsTable', () => {
  it('lists a job that needs a look first, and says why', async () => {
    serve(['*'], [job(), job({ id: 'storage-sample', lastOutcome: 'FAILED', lastError: 'no room' })]);
    renderWithProviders(<JobsTable />);

    const grid = await screen.findByRole('grid', { name: 'Jobs' });
    await within(grid).findByText('Storage sample');
    const names = within(grid)
      .getAllByRole('rowheader')
      .map((r) => r.textContent);
    expect(names).toEqual(['Storage sample', 'Housekeeping']);
    expect(within(grid).getByText('Failed')).toBeInTheDocument();
  });

  it('runs a job by keyboard and lists its runs', async () => {
    const asked: string[] = [];
    serve(
      ['*'],
      [job()],
      [
        {
          startedAt: '2026-09-30T03:30:00Z',
          completedAt: '2026-09-30T03:31:00Z',
          outcome: 'TIMED_OUT',
          error: 'Timed out after PT1H',
        },
      ],
    );
    server.use(
      http.post('*/api/v1/system/jobs/:id/run', ({ params }) => {
        asked.push(String(params.id));
        return new HttpResponse(null, { status: 202 });
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<JobsTable />);

    await user.click(await screen.findByText('Housekeeping'));
    const dialog = await screen.findByRole('dialog', { name: 'Housekeeping' });
    expect(await within(dialog).findByText('Timed out: Timed out after PT1H')).toBeInTheDocument();
    within(dialog).getByRole('button', { name: 'Run now' }).focus();
    await user.keyboard('{Enter}');

    await waitFor(() => expect(asked).toEqual(['housekeeping']));
  });

  it('says what is missing to someone who may not start a job', async () => {
    serve(['settings:read'], [job()]);
    const user = userEvent.setup();
    renderWithProviders(<JobsTable />);

    await user.click(await screen.findByText('Housekeeping'));
    const dialog = await screen.findByRole('dialog', { name: 'Housekeeping' });
    await waitFor(() => expect(within(dialog).getByRole('button', { name: 'Run now' })).toBeDisabled());
    expect(within(dialog).getByRole('button', { name: /Why running Housekeeping is unavailable/ })).toBeInTheDocument();
  });
});

describe('the words', () => {
  it('names a job and says when the limit is reached', () => {
    expect(jobName('metric-packing')).toBe('Metric packing');
    expect(untilLimit({ bytes: 1 })).toBe('Set one in Settings, Data lifecycle');
    expect(untilLimit({ bytes: 1, limitBytes: 10 })).toBe('When it is reached is known after a week');
    expect(untilLimit({ bytes: 1, limitBytes: 10, growthBytes: -1 })).toBe('Not growing');
    expect(untilLimit({ bytes: 1, limitBytes: 10, growthBytes: 1, daysToLimit: 1 })).toBe('Reached in about 1 day');
  });
});
