import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../kernel/api/paging.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { AlertDetailView } from './api.ts';

const alert = (over: Partial<AlertDetailView['alert']> = {}, rest: Partial<AlertDetailView> = {}): AlertDetailView => ({
  alert: {
    seq: 7,
    ruleId: 'r-1',
    clusterId: 'k1',
    ruleName: 'Deep orders',
    subjectKey: 'subscription:orders',
    severity: 'CRITICAL',
    value: 1200,
    startedAt: '2026-12-22T10:00:00Z',
    ...over,
  },
  subject: { label: 'subscription orders', subscription: 'orders' },
  owner: 'Checkout',
  notes: [],
  earlier: [],
  ...rest,
});

const page = () => renderAppAt('/alerts/7');

describe('AlertPage', () => {
  beforeEach(() => {
    mockKafkaCluster();
    server.use(
      http.get('*/api/v1/alerts/7', () => HttpResponse.json(alert())),
      http.get('*/api/v1/clusters/k1/audit', () =>
        HttpResponse.json({ status: 403, title: 'Forbidden' }, { status: 403 }),
      ),
      http.get('*/api/v1/clusters/k1/consumer-health', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/clusters/k1/metrics', () => HttpResponse.json({ series: [] })),
      http.get('*/api/v1/clusters/k1/events', () =>
        HttpResponse.json({
          data: [
            {
              seq: 1,
              occurredAt: '2026-12-22T09:58:00Z',
              receivedAt: '2026-12-22T09:58:00Z',
              type: 'openbroker.consumer.closed',
              destination: 'orders',
            },
          ],
          hasNext: false,
        }),
      ),
    );
  });

  it('says what fires, who owns it and who has it, what happened before, and what it cannot show', async () => {
    page();

    expect(await screen.findByRole('heading', { level: 1, name: 'orders' })).toBeInTheDocument();
    const facts = screen.getByRole('complementary', { name: 'About this alert' });
    expect(facts).toHaveTextContent('Checkout');
    expect(facts).toHaveTextContent('Nobody');
    const happened = screen.getByRole('region', { name: 'What happened' });
    expect(await within(happened).findByText('Consumer closed orders')).toBeInTheDocument();
    expect(await within(happened).findByText(/Changes are not shown: you may not read them/)).toBeInTheDocument();
  });

  it('takes the alert, and offers to give it back', async () => {
    server.use(
      http.post('*/api/v1/alerts/7/acknowledgement', () =>
        HttpResponse.json(alert({ acknowledgedBy: 'ana', acknowledgedAt: '2026-12-22T10:05:00Z' })),
      ),
    );
    page();

    await userEvent.click(await screen.findByRole('button', { name: 'Acknowledge' }));

    expect(await screen.findByRole('button', { name: 'Release' })).toBeInTheDocument();
    expect(screen.getByText('Acknowledged by ana')).toBeInTheDocument();
  });

  it('keeps the words of a note that was not saved', async () => {
    let sent = 0;
    server.use(
      http.post('*/api/v1/alerts/7/notes', () => {
        sent += 1;
        return HttpResponse.json({ title: 'Unavailable', detail: 'No database.' }, { status: 503 });
      }),
    );
    page();

    const note = await screen.findByLabelText('Add a note');
    await userEvent.click(screen.getByRole('button', { name: 'Add note' }));
    expect(screen.getByText('Write the note first.')).toBeInTheDocument();
    await userEvent.type(note, 'It was the deploy');
    await userEvent.click(screen.getByRole('button', { name: 'Add note' }));

    // The toast that says so belongs to the application's root, which this test does not mount.
    await waitFor(() => expect(sent).toBe(1));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Add note' })).not.toHaveAttribute('data-loading'));
    expect(note).toHaveValue('It was the deploy');
  });

  it('says why it ended and offers no acknowledgement then', async () => {
    server.use(
      http.get('*/api/v1/alerts/7', () =>
        HttpResponse.json(alert({ resolvedAt: '2026-12-22T10:30:00Z', closedBecause: 'RULE_DELETED' })),
      ),
    );
    page();

    expect(await screen.findByText('Ended after 30m')).toBeInTheDocument();
    expect(screen.getAllByText('Ended: its rule was deleted')).not.toHaveLength(0);
    expect(screen.queryByRole('button', { name: 'Acknowledge' })).not.toBeInTheDocument();
  });

  it('charts an ended alert over its own time', async () => {
    let asked = new URLSearchParams();
    server.use(
      http.get('*/api/v1/alerts/7', () => HttpResponse.json(alert({ resolvedAt: '2026-12-22T10:30:00Z' }))),
      http.get('*/api/v1/clusters/k1/metrics', ({ request }) => {
        asked = new URL(request.url).searchParams;
        return HttpResponse.json({
          series: [{ metric: 'openbroker.backlog', unit: 'count', points: [{ ts: '2026-12-22T10:00:00Z', value: 5 }] }],
        });
      }),
    );
    page();

    expect(await screen.findByText('Depth · around the alert')).toBeInTheDocument();
    expect(asked.get('from')).toBe('2026-12-22T09:00:00.000Z');
    expect(asked.get('to')).toBe('2026-12-22T10:45:00.000Z');
  });

  it('shows why a viewer cannot answer or write', async () => {
    mockKafkaCluster(['cluster:read', 'subscription:read', 'alert:read']);
    page();

    expect(await screen.findByRole('button', { name: 'Why answering the alert is unavailable' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Acknowledge' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Why adding a note is unavailable' })).toBeInTheDocument();
    expect(screen.getByLabelText('Add a note')).toBeDisabled();
  });

  it('says there is no such alert', async () => {
    server.use(http.get('*/api/v1/alerts/7', () => HttpResponse.json({ title: 'Not found' }, { status: 404 })));
    page();

    expect(await screen.findByText('There is no such alert')).toBeInTheDocument();
  });
});
