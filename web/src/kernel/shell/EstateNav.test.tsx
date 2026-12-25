import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { branding } from '../../branding.ts';
import { accessFor } from '../../test/accessSummary.ts';
import { manifestHandler } from '../../test/manifest.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';
import { mockKafkaCluster } from '../../test/kafkaCluster.ts';
import { paged } from '../api/paging.ts';

/** The estate's sidebar (operator-ui spec, ADR-0235), driven through the composed app and its real router. */
const ONE = {
  id: 'c1',
  name: 'prod-emea',
  health: 'OK',
  nodeCount: 2,
  updatedAt: '2026-01-01T00:00:00Z',
  environmentId: null,
  system: ARTEMIS_SYSTEM,
  kinds: ARTEMIS_KINDS,
};

function signedIn(permissions: string[], teams: unknown[] = []) {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    // As the server answers: a wildcard is spelled out, so the sidebar reads the same before and after the answer.
    http.get('*/api/v1/me/access', () =>
      HttpResponse.json({ ...accessFor([{ scopeType: 'GLOBAL', permissions }]), teams }),
    ),
  );
}

const estate = () => screen.findByRole('navigation', { name: 'Estate' });
const headings = (nav: HTMLElement) =>
  within(nav)
    .getAllByRole('group')
    .map((g) => g.firstElementChild?.textContent);

describe('the estate sidebar', () => {
  beforeEach(() => {
    window.localStorage.clear();
    server.use(
      manifestHandler(),
      http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([ONE]))),
      http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/subscriptions', () => HttpResponse.json(paged([]))),
    );
  });

  it('lists the estate under its headings, in order, leaving out a heading with no entry', async () => {
    signedIn(['*']);
    renderAppAt('/');

    const nav = await estate();
    expect(headings(nav)).toEqual(['Overview', 'Messaging', 'Activity', 'Administration']);
    const links = within(nav)
      .getAllByRole('link')
      .map((a) => a.textContent);
    expect(links).toEqual([
      'Dashboard',
      'Clusters',
      'Boards',
      'Alerts',
      'Outlook',
      'Subscriptions',
      'Catalog',
      'Message search',
      'Dependencies',
      'Inbox',
      'Operations',
      'Requests',
      'Administration',
      'Settings',
    ]);
    expect(within(nav).getByRole('link', { name: 'Dashboard' })).toHaveAttribute('aria-current', 'page');
    expect(within(nav).getByRole('link', { name: 'Clusters' })).not.toHaveAttribute('aria-current');
  });

  it('renders the estate with one cluster, and stays on the Dashboard', async () => {
    signedIn(['*']);
    const { router } = renderAppAt('/');

    expect(await screen.findByRole('heading', { level: 1, name: 'Dashboard' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/');
  });

  it('keeps an entry the viewer may not open, disabled, naming the permission', async () => {
    signedIn(['cluster:read']);
    renderAppAt('/inbox');

    const nav = await estate();
    await waitFor(() =>
      expect(within(nav).getByRole('link', { name: 'Settings' })).toHaveAttribute('aria-disabled', 'true'),
    );
    expect(within(nav).getByRole('link', { name: 'Settings' })).toHaveAccessibleDescription(
      'Opening Settings needs the settings:read permission.',
    );
    expect(within(nav).getByRole('link', { name: 'Administration' })).toHaveAccessibleDescription(
      'Opening Administration needs the user:admin permission.',
    );
  });

  it('opens Administration on its first section for a user administrator', async () => {
    signedIn(['user:admin']);
    renderAppAt('/inbox');

    const nav = await estate();
    await waitFor(() =>
      expect(within(nav).getByRole('link', { name: 'Administration' })).toHaveAttribute('href', '/admin'),
    );
  });

  it('opens Administration on Teams for the admin of a team, who holds nothing globally', async () => {
    signedIn([], [{ teamId: 't1', teamName: 'Orders', roleId: 'r1', roleName: 'TEAM_ADMIN', teamAdmin: true }]);
    renderAppAt('/inbox');

    const nav = await estate();
    await waitFor(() =>
      expect(within(nav).getByRole('link', { name: 'Administration' })).toHaveAttribute('href', '/admin?tab=teams'),
    );
  });

  it('leads back to the estate from a cluster by the brand and with g e, and the trail to the cluster', async () => {
    mockKafkaCluster();
    const user = userEvent.setup();
    const { router } = renderAppAt('/clusters/k1/topology');

    const trail = await screen.findByRole('navigation', { name: 'Breadcrumb' });
    await waitFor(() => expect(within(trail).getByRole('link', { name: 'events' })).toBeInTheDocument());
    const back = within(trail).getByRole('link', { name: 'events' });
    expect(back).toHaveAttribute('href', '/clusters/k1');
    expect(back).not.toHaveAttribute('aria-current');
    const header = within(screen.getByRole('banner'));
    expect(header.getByRole('link', { name: branding.productName })).toHaveAttribute('href', '/');
    expect(screen.queryByRole('navigation', { name: 'Estate' })).not.toBeInTheDocument();

    await user.keyboard('ge');
    await waitFor(() => expect(router.state.location.pathname).toBe('/'));
    expect(await estate()).toBeInTheDocument();
  });

  it("holds no switcher and starts with the Overview heading: the place is the header's", async () => {
    signedIn(['*']);
    renderAppAt('/');

    const nav = await estate();
    expect(within(nav).queryByRole('button', { name: /Switch cluster/ })).toBeNull();
    expect(headings(nav)[0]).toBe('Overview');
    expect(
      await within(screen.getByRole('banner')).findByRole('button', { name: 'All clusters. Switch cluster' }),
    ).toBeInTheDocument();
  });

  it('opens an estate page with g and its letter on an estate page', async () => {
    signedIn(['*']);
    const user = userEvent.setup();
    const { router } = renderAppAt('/');
    await estate();

    await user.keyboard('gc');
    await waitFor(() => expect(router.state.location.pathname).toBe('/clusters'));
  });
});
