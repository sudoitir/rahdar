import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createRoute } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { manifestView } from '../../test/manifest.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { paged } from '../api/paging.ts';
import { CONTRACT, defineFeature } from '../feature.ts';
import { rootRoute } from '../routing/roots.ts';

/**
 * The update chip in the real header (operator-ui): there for an administrator with a newer stable release out,
 * absent in every other case, and never a source of an error.
 */
const page = createRoute({ getParentRoute: () => rootRoute, path: 'page', component: () => <p>Somewhere</p> });
const features = [defineFeature({ contract: CONTRACT, id: 'settings', routes: { root: [page] } })];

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

const chip = () => screen.findByRole('button', { name: /is available/ });
const noChip = () => screen.queryByRole('button', { name: /is available/ });

/** The header is up and everything the chip waits for has had time to answer. */
async function settled() {
  await screen.findByText('Somewhere');
  await new Promise((resolve) => setTimeout(resolve, 150));
}

describe('the update chip', () => {
  beforeEach(() => localStorage.clear());

  it('shows the newest version to an administrator with one newer release out', async () => {
    serve();
    renderAppAt('/page', features);

    const button = await chip();
    expect(button).toHaveAccessibleName(`2026.12.2, a newer ${branding.productShortName} release is available`);
    expect(button).toHaveTextContent('2026.12.2');
    expect(button).not.toHaveTextContent('breaking');
  });

  it('says so in words when a release it would skip has breaking changes', async () => {
    serve({
      releases: [release('2026.12.3'), release('2026.12.2', { body: '### Breaking\n- gone' })],
    });
    renderAppAt('/page', features);

    const button = await chip();
    expect(button).toHaveTextContent('2026.12.3 · breaking');
    expect(button).toHaveAccessibleName(
      `2026.12.3 · breaking, a newer ${branding.productShortName} release is available`,
    );
  });

  it('is absent for someone without settings:write, and asks nobody', async () => {
    const calls = serve({ permissions: ['settings:read'] });
    renderAppAt('/page', features);

    await settled();
    expect(noChip()).not.toBeInTheDocument();
    expect(calls.github).toBe(0);
  });

  it('is absent when this is the newest release', async () => {
    const calls = serve({ releases: [release('2026.12.1')] });
    renderAppAt('/page', features);

    await settled();
    expect(calls.github).toBe(1);
    expect(noChip()).not.toBeInTheDocument();
  });

  it('is absent for a nightly or local build, and asks nobody', async () => {
    const calls = serve({ productVersion: null });
    renderAppAt('/page', features);

    await settled();
    expect(noChip()).not.toBeInTheDocument();
    expect(calls.github).toBe(0);
  });

  it('is absent when the setting is off, and asks nobody', async () => {
    const calls = serve({ check: 'false' });
    renderAppAt('/page', features);

    await settled();
    expect(noChip()).not.toBeInTheDocument();
    expect(calls.github).toBe(0);
  });

  it('stays quiet when both sources fail', async () => {
    serve({ github: () => new HttpResponse(null, { status: 403 }) });
    renderAppAt('/page', features);

    await settled();
    expect(noChip()).not.toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it("uses the site's list when GitHub refuses", async () => {
    serve({
      github: () => new HttpResponse(null, { status: 403 }),
      site: () =>
        HttpResponse.json({
          schema: 1,
          releases: [
            { version: '2026.12.7', publishedAt: new Date().toISOString(), url: 'https://x.test', breaking: false },
          ],
        }),
    });
    renderAppAt('/page', features);

    expect(await chip()).toHaveTextContent('2026.12.7');
  });

  it('is hidden by Skip this version, which another release brings back', async () => {
    serve();
    renderAppAt('/page', features);
    const user = userEvent.setup();

    await user.click(await chip());
    await user.click(await screen.findByRole('button', { name: 'Skip this version' }));

    expect(noChip()).not.toBeInTheDocument();
    expect(localStorage.getItem('rahdar.update-skipped')).toBe('2026.12.2');
  });

  it("links to the upgrade guide and, with one release behind, to that release's notes", async () => {
    serve();
    renderAppAt('/page', features);

    await userEvent.setup().click(await chip());

    expect(await screen.findByText('Rahdar 2026.12.2 is out')).toBeInTheDocument();
    expect(screen.getByText(/You run 2026\.12\.1 · 1 release behind · newest released 3d ago/)).toBeInTheDocument();
    const guide = screen.getByRole('link', { name: 'How to upgrade' });
    expect(guide.getAttribute('href')).toMatch(new RegExp(`^${branding.upgradeGuideUrl}\\?from=[\\d.]+&to=[\\d.]+$`));
    expect(guide).toHaveAttribute('target', '_blank');
    expect(guide).toHaveAttribute('rel', 'noopener noreferrer');
    expect(screen.getByRole('link', { name: 'Release notes' })).toHaveAttribute(
      'href',
      'https://github.com/sudoitir/rahdar/releases/tag/2026.12.2',
    );
    expect(screen.getByRole('link', { name: 'Turn off in Settings' })).toHaveAttribute(
      'href',
      expect.stringContaining('tab=settings'),
    );
  });

  it('links to every release when more than one is behind, and warns about the breaking ones', async () => {
    serve({ releases: [release('2026.12.3'), release('2026.12.2', { body: '### Breaking\n- gone' })] });
    renderAppAt('/page', features);

    await userEvent.setup().click(await chip());

    expect(await screen.findByText(/1 of the releases you would skip has breaking changes/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Release notes' })).toHaveAttribute('href', branding.releasesUrl);
  });

  it('returns focus to the chip when Escape closes it', async () => {
    serve();
    renderAppAt('/page', features);
    const user = userEvent.setup();

    const button = await chip();
    await user.click(button);
    await screen.findByText('Rahdar 2026.12.2 is out');
    await user.keyboard('{Escape}');

    await waitFor(() => expect(button).toHaveFocus());
    await waitFor(() => expect(screen.queryByText('Rahdar 2026.12.2 is out')).not.toBeInTheDocument());
  });

  it('does not ask again within a day of the last look', async () => {
    const calls = serve({ releases: [] });
    localStorage.setItem(
      'rahdar.update-check',
      JSON.stringify({
        checkedAt: Date.now() - 60_000,
        source: 'github',
        releases: [
          { version: '2026.12.2', publishedAt: new Date().toISOString(), url: 'https://x.test/2', breaking: false },
        ],
      }),
    );
    renderAppAt('/page', features);

    expect(await chip()).toHaveTextContent('2026.12.2');
    await settled();
    expect(calls.github).toBe(0);
  });

  it('asks again when the last look is more than a day old', async () => {
    const calls = serve({ releases: [release('2026.12.5')] });
    localStorage.setItem(
      'rahdar.update-check',
      JSON.stringify({ checkedAt: Date.now() - 25 * 3_600_000, source: 'github', releases: [] }),
    );
    renderAppAt('/page', features);

    expect(await chip()).toHaveTextContent('2026.12.5');
    expect(calls.github).toBe(1);
  });
});
