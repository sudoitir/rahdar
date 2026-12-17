import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { manifestHandler } from '../../test/manifest.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { paged } from '../api/paging.ts';

const radio = (name: string) => screen.findByRole('menuitemradio', { name });

describe('UserMenu', () => {
  beforeEach(() => {
    window.localStorage.clear();
    document.documentElement.removeAttribute('data-density');
    server.use(
      manifestHandler(),
      http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u1',
          username: 'viewer',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['cluster:read'] }],
        }),
      ),
    );
  });

  it('offers the two table densities, marks the one in use and applies a choice to every table', async () => {
    const user = userEvent.setup();
    renderAppAt('/');

    await user.click(await screen.findByRole('button', { name: 'User menu' }));
    expect(await radio('Compact')).toBeChecked();

    await user.click(await radio('Comfortable'));

    expect(document.documentElement.dataset.density).toBe('comfortable');
    expect(await radio('Comfortable')).toBeChecked();
    expect(JSON.parse(window.localStorage.getItem('as:density') ?? 'null')).toBe('comfortable');
  });

  it('offers the system, light and dark colour schemes, marks the one in use and applies a choice', async () => {
    const user = userEvent.setup();
    renderAppAt('/');

    await user.click(await screen.findByRole('button', { name: 'User menu' }));
    // The test harness opens in the dark scheme.
    expect(await radio('Dark')).toBeChecked();

    await user.click(await radio('Light'));

    expect(document.documentElement).toHaveAttribute('data-mantine-color-scheme', 'light');
    expect(await radio('Light')).toBeChecked();
    expect(await radio('System')).not.toBeChecked();
  });

  const item = (name: string) => screen.queryByRole('menuitem', { name, hidden: true });

  it('does not offer Administration, which is in the estate sidebar (ADR-0235)', async () => {
    server.use(
      http.get('*/api/v1/me/access', () =>
        HttpResponse.json({ permissions: ['user:admin'], anywhere: [], canSeeCluster: null, teams: [] }),
      ),
    );
    const user = userEvent.setup();
    renderAppAt('/');

    await user.click(await screen.findByRole('button', { name: 'User menu' }));
    await screen.findByRole('menuitem', { name: 'Account', hidden: true });

    expect(item('Administration')).toBeNull();
  });

  it('keeps the design system out of the menu: the palette and its address still reach it', async () => {
    const user = userEvent.setup();
    renderAppAt('/');

    await user.click(await screen.findByRole('button', { name: 'User menu' }));
    await screen.findByRole('menuitem', { name: 'Account', hidden: true });

    expect(item('Design system')).toBeNull();
  });
});
