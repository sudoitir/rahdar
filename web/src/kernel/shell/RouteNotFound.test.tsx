import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';

import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

const paged = (data: unknown[]) => ({ data, count: data.length, page: 1, pageSize: 50, hasNext: false });

describe('RouteNotFound', () => {
  function signedIn() {
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({ id: 'u1', username: 'ops', mustChangePassword: false, grants: [] }),
      ),
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    );
  }

  it('names the unknown address as typed, says where cluster pages open from, and leads to the estate', async () => {
    signedIn();
    renderAppAt('/no-such-page');

    const title = await screen.findByRole('heading', { level: 1, name: 'Page not found' });
    expect(screen.getByText('/no-such-page', { selector: 'code' })).toBeInTheDocument();
    expect(title.parentElement).toHaveTextContent('Nothing in Rahdar is at /no-such-page.');
    expect(screen.getByRole('region', { name: 'Check the address' })).toHaveTextContent(
      "A cluster's pages open from that cluster: choose it in the switcher in the header, or start from the estate.",
    );
    expect(screen.getByRole('link', { name: 'Go to the estate' })).toHaveAttribute('href', '/');
  });

  it('moves focus to the heading, so the page is announced where the address changed', async () => {
    signedIn();
    renderAppAt('/no-such-page');

    expect(await screen.findByRole('heading', { level: 1, name: 'Page not found' })).toHaveFocus();
  });
});
