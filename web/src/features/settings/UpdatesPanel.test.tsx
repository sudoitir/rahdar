import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createRoute } from '@tanstack/react-router';

import { paged } from '../../kernel/api/paging.ts';
import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { rootRoute } from '../../kernel/routing/roots.ts';
import { manifestView } from '../../test/manifest.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { UpdatesPanel } from './UpdatesPanel.tsx';

/** The Updates tab of Administration: the facts of the check, a way to run it now, and the reasons it may not run. */
const route = createRoute({ getParentRoute: () => rootRoute, path: 'updates', component: UpdatesPanel });
const features = [defineFeature({ contract: CONTRACT, id: 'settings', routes: { root: [route] } })];

const SITE = 'https://rahdar.dev/releases.json';
const SETTING = 'updates.check-for-releases';

const release = (version: string, over: Record<string, unknown> = {}) => ({
  version,
  url: `https://github.com/sudoitir/rahdar/releases/tag/${version}`,
  publishedAt: new Date(Date.now() - 3 * 24 * 3_600_000).toISOString(),
  breaking: false,
  ...over,
});

const updatesSetting = (value: string) => ({
  settings: {
    [SETTING]: {
      value,
      overridden: value === 'false',
      defaultValue: 'true',
      group: 'Updates',
      label: 'Check for new releases',
      hint: 'Once a day.',
      kind: 'BOOLEAN',
      category: 'settings',
      categoryTitle: 'Settings',
      pending: [],
    },
  },
});

/** Who is signed in, what the manifest says is running, and what the settings and the site answer. */
function serve({
  permissions = ['*'],
  productVersion = '2026.12.1' as string | null,
  check = 'true',
  releases = [release('2026.12.2')] as unknown[],
  site = undefined as (() => Response | Promise<Response>) | undefined,
} = {}) {
  const calls = { site: 0 };
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'ops',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
      }),
    ),
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/manifest', () => HttpResponse.json({ ...manifestView(), productVersion })),
    http.get('*/api/v1/settings', () => HttpResponse.json(updatesSetting(check))),
    http.get(SITE, () => {
      calls.site += 1;
      return site ? site() : HttpResponse.json({ schema: 1, releases });
    }),
  );
  return calls;
}

describe('the Updates tab', () => {
  beforeEach(() => localStorage.clear());

  it('states the running version, the newest release and where it was read', async () => {
    serve({ releases: [release('2026.12.3'), release('2026.12.1')] });
    renderAppAt('/updates', features);

    expect(await screen.findByText('1 newer release')).toBeInTheDocument();
    expect(screen.getByText('Running version').nextElementSibling).toHaveTextContent('2026.12.1');
    expect(screen.getByText('Newest release').nextElementSibling).toHaveTextContent('2026.12.3');
    expect(screen.getByText('Last checked').nextElementSibling).toHaveTextContent('from rahdar.dev');
    expect(screen.getByRole('link', { name: 'How to upgrade' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Release notes' })).toBeInTheDocument();
    expect(
      screen.getByText(
        "Your browser asks rahdar.dev, the project's site, at most once a day. This server never contacts it.",
      ),
    ).toBeInTheDocument();
  });

  it('names the breaking releases in the sentence, oldest first', async () => {
    serve({ releases: [release('2026.12.3', { breaking: true }), release('2026.12.2', { breaking: true })] });
    renderAppAt('/updates', features);

    expect(await screen.findByText('2 newer releases, 2 with breaking changes')).toBeInTheDocument();
    expect(
      screen.getByText('2026.12.2 and 2026.12.3 have breaking changes. Read their notes before upgrading.'),
    ).toBeInTheDocument();
  });

  it('says Up to date when nothing newer is out, with only Check now to press', async () => {
    serve({ releases: [release('2026.12.1')] });
    renderAppAt('/updates', features);

    expect(await screen.findByText('Up to date')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'How to upgrade' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Check now' })).toBeInTheDocument();
  });

  it('says a nightly or local build is not checked, with no rows that promise a check', async () => {
    const calls = serve({ productVersion: null });
    renderAppAt('/updates', features);

    expect(await screen.findByText('Not checked for nightly or local builds')).toBeInTheDocument();
    expect(screen.getByText('Running version').nextElementSibling).toHaveTextContent('Nightly or local build');
    expect(screen.queryByText('Newest release')).not.toBeInTheDocument();
    expect(screen.queryByText('Last checked')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Check now' })).not.toBeInTheDocument();
    expect(calls.site).toBe(0);
  });

  it('says checking is turned off and links to the setting', async () => {
    const calls = serve({ check: 'false' });
    renderAppAt('/updates', features);

    expect(await screen.findByText('Checking is turned off')).toBeInTheDocument();
    expect(screen.queryByText('Last checked')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Turn it on in Settings' })).toHaveAttribute(
      'href',
      expect.stringContaining('tab=settings'),
    );
    expect(calls.site).toBe(0);
  });

  it('says who is told about new releases to someone without settings:write', async () => {
    const calls = serve({ permissions: ['settings:read'] });
    renderAppAt('/updates', features);

    expect(
      await screen.findByText('Only users who may change settings are told about new releases (settings:write).'),
    ).toBeInTheDocument();
    expect(calls.site).toBe(0);
  });

  it('shows a skipped version and brings it back with Show it again', async () => {
    localStorage.setItem('rahdar.update-skipped', '2026.12.2');
    serve();
    renderAppAt('/updates', features);
    const user = userEvent.setup();

    expect(await screen.findByText('Skipped')).toBeInTheDocument();
    expect(screen.getByText('Skipped').nextElementSibling).toHaveTextContent('2026.12.2');
    await user.click(screen.getByRole('button', { name: 'Show it again' }));

    expect(screen.queryByText('Skipped')).not.toBeInTheDocument();
    expect(localStorage.getItem('rahdar.update-skipped')).toBeNull();
  });

  it('is busy while it checks, cannot be pressed twice, and announces the outcome', async () => {
    let answer = [release('2026.12.1')];
    // The pressed check is held open until the test has pressed the busy button, however slow the runner.
    let releaseHeld: () => void = () => undefined;
    const held = new Promise<void>((resolve) => {
      releaseHeld = resolve;
    });
    const calls = serve({
      site: async () => {
        if (calls.site > 1) await held;
        return HttpResponse.json({ schema: 1, releases: answer });
      },
    });
    renderAppAt('/updates', features);
    const user = userEvent.setup();

    const button = await screen.findByRole('button', { name: 'Check now' });
    // The tab's own first look runs once the grants and the setting are in; the press comes after it.
    await waitFor(() => expect(calls.site).toBe(1));
    await waitFor(() => expect(button).toHaveAttribute('aria-busy', 'false'));
    answer = [release('2026.12.3'), release('2026.12.2'), release('2026.12.1')];
    await user.click(button);

    const busy = screen.getByRole('button', { name: 'Checking…' });
    expect(busy).toHaveAttribute('aria-busy', 'true');
    expect(busy).toHaveAttribute('aria-disabled', 'true');
    await user.click(busy);
    releaseHeld();

    expect(await screen.findByText('Checked: 2 newer releases out.')).toBeInTheDocument();
    expect(calls.site).toBe(2);
    expect(screen.getByRole('button', { name: 'Check now' })).toHaveAttribute('aria-busy', 'false');
  });

  it('states the cause in words when the site cannot be read, and never succeeded', async () => {
    serve({ site: () => new HttpResponse(null, { status: 503 }) });
    renderAppAt('/updates', features);

    expect(await screen.findByText('Check failed')).toBeInTheDocument();
    expect(screen.getByText(/rahdar\.dev answered 503\. Being offline is normal/)).toBeInTheDocument();
    expect(screen.getByText('Could not check')).toBeInTheDocument();
    expect(screen.getByText('Check failed')).toBeInTheDocument();
    expect(screen.getByText('Last checked').nextElementSibling).toHaveTextContent('Never succeeded');
    expect(screen.queryByRole('link', { name: 'How to upgrade' })).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Check now' })).toBeEnabled());
  });

  it('shows a hidden failure notice and brings it back with Show it again', async () => {
    localStorage.setItem(
      'rahdar.update-check-failure',
      JSON.stringify({ failedAt: Date.now(), cause: 'rahdar.dev answered 503' }),
    );
    localStorage.setItem('rahdar.update-check-failure-hidden', String(Date.now() + 3 * 24 * 3_600_000));
    serve();
    renderAppAt('/updates', features);
    const user = userEvent.setup();

    expect(await screen.findByText('Failure notice')).toBeInTheDocument();
    expect(screen.getByText('Failure notice').nextElementSibling).toHaveTextContent('Hidden until');
    await user.click(screen.getByRole('button', { name: 'Show it again' }));

    expect(screen.queryByText('Failure notice')).not.toBeInTheDocument();
    expect(localStorage.getItem('rahdar.update-check-failure-hidden')).toBeNull();
  });
});
