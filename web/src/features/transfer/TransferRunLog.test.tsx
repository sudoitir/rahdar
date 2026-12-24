import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import { Notifications, notifications } from '@mantine/notifications';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { LogTransferRunView as Run } from './api.ts';
import { clusterHandlers, logRun, meHandler } from './fixtures.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'c1', runId: 'r1' }),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const { TransferRunView } = await import('./TransferRunView.tsx');

afterEach(() => act(() => notifications.clean()));

function show(over: Partial<Run>, permissions?: string[]) {
  server.use(
    meHandler(permissions),
    ...clusterHandlers(),
    http.get('*/api/v1/clusters/c1/transfers/runs/r1', () => HttpResponse.json(logRun(over))),
  );
  return renderWithProviders(
    <>
      <Notifications />
      <TransferRunView />
    </>,
  );
}

const state = () => screen.findByRole('status', { name: 'Copy state' });

describe('the page of a copy of a log', () => {
  it('is one page with a single h1, its state in words and a row per partition', async () => {
    show({});

    expect(await screen.findByRole('heading', { level: 1, name: 'Copy 1,000 records' })).toBeInTheDocument();
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
    expect(await state()).toHaveTextContent('Running. 420 records copied so far.');
    const table = await screen.findByRole('table', { name: 'Partitions of this copy' });
    expect(within(table).getAllByRole('row').length).toBeGreaterThanOrEqual(3);
    expect(within(table).getByText('next offset 300 of 500')).toBeInTheDocument();
    expect(within(table).getByText('310 after', { exact: false })).toBeInTheDocument();
    expect(screen.getByText('Keeps partitions: both topics have 2.')).toBeInTheDocument();
  });

  it('says a partial run lost records to retention, and never a number it does not know', async () => {
    show({ state: 'PARTIAL', missing: 7, copied: 993, estimate: null });

    expect(await state()).toHaveTextContent('7 selected records were gone before they were read');
    expect(screen.getByText('Unavailable')).toBeInTheDocument();
    expect(screen.getByText('The selection’s size was not known at preview.', { exact: false })).toBeInTheDocument();
  });

  it('says which records a re-drive did not send, and does not call them gone', async () => {
    show({ purpose: 'REDRIVE', state: 'PARTIAL', copied: 1, missing: 2, unresolved: 0, headersOnly: 2, estimate: 3 });

    expect(await state()).toHaveTextContent(
      '1 record copied and 2 records left out: not sent, or gone before they were read',
    );
    expect(screen.getByText('Not sent · headers only')).toBeInTheDocument();
    expect(screen.getByText(/they do not hold the original record/i)).toBeInTheDocument();
  });

  it('names the batch that may be duplicated when a run stopped mid-flight, and offers Resume', async () => {
    show({
      state: 'INTERRUPTED',
      resumable: true,
      inDoubt: 500,
      progress: [
        {
          partition: 0,
          next: 200,
          until: 500,
          copied: 200,
          missing: 0,
          inDoubtUntil: 700,
          targetEndBefore: 0,
          targetEndAfter: null,
        },
      ],
    });

    expect(await screen.findByText('Possibly duplicated')).toBeInTheDocument();
    expect(screen.getByText(/Up to 500 records may be on the target twice/)).toBeInTheDocument();
    expect(screen.getByText('up to offset 700')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Resume' })).toBeEnabled();
  });

  it('resumes through the resume endpoint', async () => {
    let resumed = 0;
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/runs/r1/resume', () => {
        resumed += 1;
        return HttpResponse.json(logRun({ state: 'RUNNING' }), { status: 202 });
      }),
    );
    show({ state: 'STOPPED', resumable: true });

    await userEvent.click(await screen.findByRole('button', { name: 'Resume' }));

    await waitFor(() => expect(resumed).toBe(1));
  });

  it('stops only after the stop is confirmed', async () => {
    let stopped = 0;
    server.use(
      http.post('*/api/v1/clusters/c1/transfers/runs/r1/stop', () => {
        stopped += 1;
        return HttpResponse.json(logRun({ state: 'STOPPED', resumable: true }), { status: 202 });
      }),
    );
    show({});

    await userEvent.click(await screen.findByRole('button', { name: 'Stop' }));
    const dialog = await screen.findByRole('dialog', { name: 'Stop this copy?' });
    expect(stopped).toBe(0);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Stop' }));

    await waitFor(() => expect(stopped).toBe(1));
  });

  it('keeps Return, disabled, with the reason it cannot be returned', async () => {
    show({ state: 'DONE' });

    const button = await screen.findByRole('button', { name: 'Return' });
    expect(button).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Why returning this copy is unavailable' }));
    expect(await screen.findByText(/target keeps its records/)).toBeInTheDocument();
  });

  it('explains why Stop is unavailable to someone who may not produce to the target', async () => {
    show({}, ['message:read']);

    const explain = await screen.findByRole('button', { name: 'Why stopping this copy is unavailable' });
    expect(screen.getByRole('button', { name: 'Stop' })).toBeDisabled();
    await userEvent.click(explain);
    expect(await screen.findByText(/Produce messages/)).toBeInTheDocument();
  });
});
