import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { Notifications, notifications } from '@mantine/notifications';
import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../kernel/api/paging.ts';
import { localZone } from '../../kernel/time/timezone.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { MaintenanceNotice, MaintenancePanel } from './MaintenancePanel.tsx';

const HOUR = 3_600_000;
const at = (hours: number) => new Date(Date.now() + hours * HOUR).toISOString();

const window = (over: Record<string, unknown> = {}) => ({
  id: 'w1',
  clusterId: 'c1',
  startsAt: at(-1),
  endsAt: at(1),
  subscriptionPattern: null,
  reason: 'Upgrade of the brokers',
  createdBy: 'ana',
  createdAt: at(-1),
  ...over,
});

function mock(windows: unknown[], permissions = ['alert:read', 'alert:write']) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'ops',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters/c1/maintenance', () => HttpResponse.json(paged(windows))),
  );
}

const show = () =>
  renderWithProviders(
    <>
      <Notifications />
      <MaintenanceNotice clusterId="c1" />
      <MaintenancePanel clusterId="c1" />
    </>,
  );

describe('maintenance', () => {
  beforeEach(() => mock([]));
  afterEach(() => act(() => notifications.clean()));

  it('starts a window over the chosen subscriptions, and asks for a reason first', async () => {
    let sent: Record<string, unknown> | undefined;
    server.use(
      http.post('*/api/v1/clusters/c1/maintenance', async ({ request }) => {
        sent = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json(window(), { status: 201 });
      }),
    );
    show();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Start maintenance' }));
    expect(await screen.findByText(/Say what the work is/)).toBeInTheDocument();
    expect(sent).toBeUndefined();

    await user.type(screen.getByLabelText('Reason'), 'Upgrade');
    await user.type(screen.getByLabelText('Subscriptions'), 'orders.*');
    await user.click(screen.getByRole('button', { name: 'Start maintenance' }));

    await waitFor(() =>
      expect(sent).toMatchObject({ reason: 'Upgrade', subscriptionPattern: 'orders.*', minutes: 120 }),
    );
    expect(sent).not.toHaveProperty('startsAt');
  });

  it('names the time zone a start is read in, never the setting that chooses it', async () => {
    show();
    expect(await screen.findByText(/^Empty starts now\. In .+\.$/)).toHaveTextContent(localZone());
  });

  it('says above the alerts that nobody is told, and ends the window', async () => {
    let ended = false;
    mock([window()]);
    server.use(
      http.delete('*/api/v1/clusters/c1/maintenance/w1', () => {
        ended = true;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    show();

    const end = await screen.findByRole('button', { name: 'End now' });
    expect(screen.getByText(/^Maintenance until .*: Upgrade of the brokers$/)).toBeInTheDocument();
    await userEvent.setup().click(end);

    await waitFor(() => expect(ended).toBe(true));
  });

  it('shows no notice for a planned window, and offers to drop it', async () => {
    mock([window({ startsAt: at(2), endsAt: at(3) })]);
    show();

    expect(await screen.findByRole('button', { name: 'Drop: Upgrade of the brokers' })).toBeInTheDocument();
    expect(screen.queryByText(/recorded and not sent\.$/)).not.toBeInTheDocument();
  });

  it('shows why a viewer cannot start one', async () => {
    mock([], ['alert:read']);
    show();

    expect(await screen.findByRole('button', { name: 'Why maintenance is unavailable' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Start maintenance' })).toBeDisabled();
  });
});
