import { afterEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { Notifications, notifications } from '@mantine/notifications';
import { act, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { paged } from '../../kernel/api/paging.ts';
import { holdButton } from '../../test/hold.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ServiceAccountsPanel } from './ServiceAccountsPanel.tsx';

const DEPLOY = {
  id: 'sa1',
  name: 'deploy-pipeline',
  disabled: false,
  createdAt: '2026-12-01T09:00:00Z',
  createdBy: 'ada',
  grants: [{ roleName: 'OPERATOR', roleId: 'r1', scopeType: 'GLOBAL', scopeId: null }],
};

const permission = (action: string) => ({
  action,
  label: action,
  featureId: 'clusters',
  featureTitle: 'Clusters',
  scope: 'CLUSTER',
  resourceTypes: [],
  requires: [],
});

function serve(accounts: object[]) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'ada',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/service-accounts', () => HttpResponse.json(paged(accounts))),
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/roles', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/mcp/tools', () => new HttpResponse(null, { status: 404 })),
  );
}

function renderPanel() {
  return renderWithProviders(
    <>
      <Notifications />
      <ServiceAccountsPanel />
    </>,
  );
}

afterEach(() => act(() => notifications.clean()));

describe('ServiceAccountsPanel', () => {
  it('lists the accounts with their roles and who created them', async () => {
    serve([DEPLOY]);
    renderPanel();

    expect(await screen.findByText('deploy-pipeline')).toBeInTheDocument();
    expect(within(screen.getByRole('list', { name: 'Roles of deploy-pipeline' })).getByText('OPERATOR')).toBeVisible();
  });

  it('creates one, and explains a taken name beside the field', async () => {
    serve([]);
    const asked: unknown[] = [];
    server.use(
      http.post('*/api/v1/service-accounts', async ({ request }) => {
        asked.push(await request.json());
        return asked.length === 1
          ? HttpResponse.json(
              {
                type: 'https://rahdar.dev/problems/duplicate-username',
                title: 'Conflict',
                detail: "A user or service account named 'ci' already exists.",
              },
              { status: 409 },
            )
          : HttpResponse.json({ ...DEPLOY, name: 'ci-2' }, { status: 201 });
      }),
    );
    const user = userEvent.setup();
    renderPanel();

    await user.click(await screen.findByRole('button', { name: 'New service account' }));
    const name = await screen.findByRole('textbox', { name: /Name/ });
    await user.type(name, 'ci');
    await user.click(screen.getByRole('button', { name: 'Create service account' }));
    expect(await screen.findByText("A user or service account named 'ci' already exists.")).toBeInTheDocument();
    await user.type(name, '-2');
    await user.click(screen.getByRole('button', { name: 'Create service account' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Created service account ci-2');
    expect(asked).toEqual([{ name: 'ci' }, { name: 'ci-2' }]);
  });

  it('says so when creating one waits for approval', async () => {
    serve([]);
    server.use(
      http.post('*/api/v1/service-accounts', () =>
        HttpResponse.json(
          { heldOperation: { id: 'h1', summary: 'Create service account ci' } },
          { status: 202, headers: { 'X-Rahdar-Held-Operation': 'h1' } },
        ),
      ),
    );
    const user = userEvent.setup();
    renderPanel();

    await user.click(await screen.findByRole('button', { name: 'New service account' }));
    await user.type(await screen.findByRole('textbox', { name: /Name/ }), 'ci');
    await user.click(screen.getByRole('button', { name: 'Create service account' }));

    expect(await screen.findByText(/sent for approval/i)).toBeInTheDocument();
    await expect.poll(() => screen.queryByRole('dialog')).toBeNull();
  });

  it('disables one only after the button is held', async () => {
    serve([DEPLOY]);
    let body: unknown;
    server.use(
      http.put('*/api/v1/users/sa1/disabled', async ({ request }) => {
        body = await request.json();
        return HttpResponse.json({});
      }),
    );
    const user = userEvent.setup();
    renderPanel();

    await user.click(await screen.findByRole('switch', { name: 'Disable deploy-pipeline' }));
    await holdButton(await screen.findByRole('button', { name: 'Disable account' }));

    await expect.poll(() => body).toEqual({ disabled: true });
  });

  it('offers a key only what the account holds, not what the administrator holds', async () => {
    serve([DEPLOY]);
    server.use(
      http.get('*/api/v1/tokens/service-accounts/sa1', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/tokens/policy', () =>
        HttpResponse.json({
          maxLifetime: 'P90D',
          latestExpiry: new Date(Date.now() + 90 * 86_400_000).toISOString(),
          rotationOverlap: 'P1D',
        }),
      ),
      http.get('*/api/v1/permissions', () =>
        HttpResponse.json(paged([permission('cluster:read'), permission('cluster:write')])),
      ),
      http.get('*/api/v1/users/sa1/access-check', () =>
        HttpResponse.json(
          paged([
            { action: 'cluster:read', allowed: true, sources: [] },
            { action: 'cluster:write', allowed: false, sources: [] },
          ]),
        ),
      ),
    );
    const user = userEvent.setup();
    renderPanel();

    await user.click(await screen.findByRole('button', { name: 'API keys of deploy-pipeline' }));
    expect(await screen.findByText(/You cannot approve a change that deploy-pipeline asks for/)).toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: 'New key' }));

    expect(await screen.findByText('Only what deploy-pipeline holds at this scope is offered.')).toBeInTheDocument();
    // One of the two permissions in the catalogue: the administrator holds both.
    expect(await screen.findByRole('button', { name: /Clusters, 0 of 1 selected/ })).toBeInTheDocument();
  });
});
