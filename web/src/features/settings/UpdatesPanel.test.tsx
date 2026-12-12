import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse, delay } from 'msw';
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

const GITHUB = 'https://api.github.com/repos/sudoitir/rahdar/releases';
const SITE = 'https://rahdar.dev/releases.json';
const SETTING = 'updates.check-for-releases';

const release = (tag: string, over: Record<string, unknown> = {}) => ({
  tag_name: tag,
  html_url: `https://github.com/sudoitir/rahdar/releases/tag/${tag}`,
  published_at: new Date(Date.now() - 3 * 24 * 3_600_000).toISOString(),
  draft: false,
  prerelease: false,
  body: '### Added\n- a thing',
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

/** Who is signed in, what the manifest says is running, and what the settings and GitHub answer. */
function serve({
  permissions = ['*'],
  productVersion = '2026.12.1' as string | null,
  check = 'true',
  releases = [release('2026.12.2')] as unknown[],
  github = undefined as (() => Response | Promise<Response>) | undefined,
  site = undefined as (() => Response) | undefined,
} = {}) {
  const calls = { github: 0, site: 0 };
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
    http.get(GITHUB, () => {
      calls.github += 1;
      return github ? github() : HttpResponse.json(releases);
    }),
    http.get(SITE, () => {
      calls.site += 1;
      return site ? site() : HttpResponse.error();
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
    expect(screen.getByText('Last checked').nextElementSibling).toHaveTextContent('via GitHub');
    expect(screen.getByRole('link', { name: 'How to upgrade' })).toBeInTheDocument();
    expect(screen.getByText(/at most once a day\. This server never contacts either\./)).toBeInTheDocument();
  });

  it('says Up to date when nothing newer is out', async () => {
    serve({ releases: [release('2026.12.1')] });
    renderAppAt('/updates', features);

    expect(await screen.findByText('Up to date')).toBeInTheDocument();
  });

  it('says a nightly or local build is not checked', async () => {
    const calls = serve({ productVersion: null });
    renderAppAt('/updates', features);

    expect(await screen.findByText('This is a nightly or local build; releases are not checked.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Check now' })).not.toBeInTheDocument();
    expect(calls.github).toBe(0);
  });

  it('says checking is turned off and links to the setting', async () => {
    const calls = serve({ check: 'false' });
    renderAppAt('/updates', features);

    expect(await screen.findByText('Checking is turned off')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Turn it on in Settings' })).toHaveAttribute(
      'href',
      expect.stringContaining('tab=settings'),
    );
    expect(calls.github).toBe(0);
  });

  it('is busy while it checks, cannot be pressed twice, and announces the outcome', async () => {
    let answer = [release('2026.12.1')];
    const calls = serve({
      github: async () => {
        await delay(60);
        return HttpResponse.json(answer);
      },
    });
    renderAppAt('/updates', features);
    const user = userEvent.setup();

    const button = await screen.findByRole('button', { name: 'Check now' });
    answer = [release('2026.12.3'), release('2026.12.2'), release('2026.12.1')];
    await user.click(button);

    const busy = screen.getByRole('button', { name: 'Checking…' });
    expect(busy).toHaveAttribute('aria-busy', 'true');
    expect(busy).toHaveAttribute('aria-disabled', 'true');
    await user.click(busy);

    expect(await screen.findByText('Checked: 2 newer releases out.')).toBeInTheDocument();
    expect(calls.github).toBe(2);
    expect(screen.getByRole('button', { name: 'Check now' })).toHaveAttribute('aria-busy', 'false');
  });

  it('states both causes in words when neither source answers', async () => {
    serve({ github: () => new HttpResponse(null, { status: 403 }) });
    renderAppAt('/updates', features);

    expect(
      await screen.findByText(/GitHub answered 403 \(rate limit\); rahdar\.dev could not be reached/),
    ).toBeInTheDocument();
    expect(screen.getByText('Could not check')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Check now' })).toBeEnabled());
  });
});
