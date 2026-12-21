import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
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

const SITE = 'https://rahdar.dev/releases.json';
const SETTING = 'updates.check-for-releases';
const FAILED = "Can't check for updates";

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
  access = undefined as (() => Response | Promise<Response>) | undefined,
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
  if (access) server.use(http.get('*/api/v1/me/access', access));
  return calls;
}

const chip = () => screen.findByRole('button', { name: /is available/ });
const noChip = () => screen.queryByRole('button', { name: /is available/ });
const failedChip = () => screen.findByRole('button', { name: FAILED });
const noFailedChip = () => screen.queryByRole('button', { name: FAILED });

/** The header is up and everything the chip waits for has had time to answer. */
async function settled() {
  await screen.findByText('Somewhere');
  await new Promise((resolve) => setTimeout(resolve, 150));
}

describe('the update chip', () => {
  beforeEach(() => localStorage.clear());
  afterEach(() => vi.restoreAllMocks());

  it('shows the newest version to an administrator with one newer release out', async () => {
    serve();
    renderAppAt('/page', features);

    const button = await chip();
    expect(button).toHaveAccessibleName(`2026.12.2, a newer ${branding.productShortName} release is available`);
    expect(button).toHaveTextContent('2026.12.2');
    expect(button).not.toHaveTextContent('breaking');
  });

  it('says so in words when a release it would skip has breaking changes', async () => {
    serve({ releases: [release('2026.12.3'), release('2026.12.2', { breaking: true })] });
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
    expect(noFailedChip()).not.toBeInTheDocument();
    expect(calls.site).toBe(0);
  });

  it('asks nobody and shows nothing while the grants are still loading', async () => {
    const calls = serve({ access: () => new Promise<Response>(() => undefined) });
    renderAppAt('/page', features);

    await settled();
    expect(noChip()).not.toBeInTheDocument();
    expect(noFailedChip()).not.toBeInTheDocument();
    expect(calls.site).toBe(0);
  });

  it('is absent when this is the newest release', async () => {
    const calls = serve({ releases: [release('2026.12.1')] });
    renderAppAt('/page', features);

    // The look is over once its answer is stored, however long the machine took: only then does absence mean anything.
    await waitFor(() => expect(localStorage.getItem('rahdar.update-check')).toContain('2026.12.1'));
    await settled();
    expect(calls.site).toBe(1);
    expect(noChip()).not.toBeInTheDocument();
    expect(noFailedChip()).not.toBeInTheDocument();
  });

  it('is absent for a nightly or local build, and asks nobody', async () => {
    const calls = serve({ productVersion: null });
    renderAppAt('/page', features);

    await settled();
    expect(noChip()).not.toBeInTheDocument();
    expect(calls.site).toBe(0);
  });

  it('is absent when the setting is off, and asks nobody', async () => {
    const calls = serve({ check: 'false' });
    renderAppAt('/page', features);

    await settled();
    expect(noChip()).not.toBeInTheDocument();
    expect(noFailedChip()).not.toBeInTheDocument();
    expect(calls.site).toBe(0);
  });

  it('keeps rendering when the browser blocks storage', async () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new DOMException('blocked', 'SecurityError');
    });
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('blocked', 'SecurityError');
    });
    serve();
    renderAppAt('/page', features);

    expect(await chip()).toHaveTextContent('2026.12.2');
  });

  it('keeps rendering for someone who is not an administrator when the browser blocks storage', async () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new DOMException('blocked', 'SecurityError');
    });
    serve({ permissions: ['settings:read'] });
    renderAppAt('/page', features);

    await settled();
    expect(noChip()).not.toBeInTheDocument();
  });

  it('is hidden by Skip, which another release brings back', async () => {
    serve();
    renderAppAt('/page', features);
    const user = userEvent.setup();

    await user.click(await chip());
    await user.click(await screen.findByRole('button', { name: 'Skip 2026.12.2' }));

    expect(noChip()).not.toBeInTheDocument();
    expect(localStorage.getItem('rahdar.update-skipped')).toBe('2026.12.2');
  });

  it("links to the upgrade guide and, with one release behind, to that release's notes", async () => {
    serve();
    renderAppAt('/page', features);

    await userEvent.setup().click(await chip());

    expect(await screen.findByText('Rahdar 2026.12.2 is out')).toBeInTheDocument();
    expect(screen.getByRole('dialog')).toHaveAccessibleName('Rahdar 2026.12.2 is out');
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

  it('links to every release when more than one is behind, and names the breaking ones', async () => {
    serve({ releases: [release('2026.12.3'), release('2026.12.2', { breaking: true })] });
    renderAppAt('/page', features);

    await userEvent.setup().click(await chip());

    expect(
      await screen.findByText('2026.12.2 has breaking changes. Read its notes before upgrading.'),
    ).toBeInTheDocument();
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
        releases: [release('2026.12.2')],
      }),
    );
    renderAppAt('/page', features);

    expect(await chip()).toHaveTextContent('2026.12.2');
    await settled();
    expect(calls.site).toBe(0);
  });

  it('asks again when the last look is more than a day old', async () => {
    const calls = serve({ releases: [release('2026.12.5')] });
    localStorage.setItem(
      'rahdar.update-check',
      JSON.stringify({ checkedAt: Date.now() - 25 * 3_600_000, releases: [] }),
    );
    renderAppAt('/page', features);

    expect(await chip()).toHaveTextContent('2026.12.5');
    expect(calls.site).toBe(1);
  });
});

describe('the chip for a check that failed', () => {
  beforeEach(() => localStorage.clear());

  const unreachable = () => HttpResponse.error();

  it('shows a quiet chip to an administrator, with the cause, and nothing else in the header', async () => {
    serve({ site: unreachable });
    renderAppAt('/page', features);
    const user = userEvent.setup();

    const button = await failedChip();
    expect(noChip()).not.toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await user.click(button);

    expect(await screen.findByRole('dialog')).toHaveAccessibleName(FAILED);
    expect(
      screen.getByText('rahdar.dev could not be reached from this browser. Nothing else is affected.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Turn off in Settings' })).toBeInTheDocument();
  });

  it('names the status when the site refuses', async () => {
    serve({ site: () => new HttpResponse(null, { status: 503 }) });
    renderAppAt('/page', features);

    await userEvent.setup().click(await failedChip());

    expect(await screen.findByText('rahdar.dev answered 503. Nothing else is affected.')).toBeInTheDocument();
  });

  it('is absent for someone without settings:write', async () => {
    serve({ permissions: ['settings:read'], site: unreachable });
    renderAppAt('/page', features);

    await settled();
    expect(noFailedChip()).not.toBeInTheDocument();
  });

  it('is hidden for 7 days by Hide for 7 days', async () => {
    serve({ site: unreachable });
    renderAppAt('/page', features);
    const user = userEvent.setup();

    await user.click(await failedChip());
    await user.click(await screen.findByRole('button', { name: 'Hide for 7 days' }));

    expect(noFailedChip()).not.toBeInTheDocument();
    const until = Number(localStorage.getItem('rahdar.update-check-failure-hidden'));
    expect(until).toBeGreaterThan(Date.now() + 6.9 * 24 * 3_600_000);
  });

  it('stays hidden after a reload until the time passes', async () => {
    const calls = serve({ site: unreachable });
    localStorage.setItem('rahdar.update-check-failure', JSON.stringify({ failedAt: Date.now(), cause: 'x' }));
    localStorage.setItem('rahdar.update-check-failure-hidden', String(Date.now() + 3_600_000));
    renderAppAt('/page', features);

    await settled();
    expect(noFailedChip()).not.toBeInTheDocument();
    expect(calls.site).toBe(0);
  });

  it('does not ask again on a reload within a day of a failure', async () => {
    const calls = serve({ site: unreachable });
    localStorage.setItem(
      'rahdar.update-check-failure',
      JSON.stringify({ failedAt: Date.now() - 3_600_000, cause: 'rahdar.dev answered 503' }),
    );
    renderAppAt('/page', features);

    expect(await failedChip()).toBeInTheDocument();
    await settled();
    expect(calls.site).toBe(0);
  });

  it('asks again when the remembered failure is more than a day old', async () => {
    const calls = serve({ site: unreachable });
    localStorage.setItem(
      'rahdar.update-check-failure',
      JSON.stringify({ failedAt: Date.now() - 25 * 3_600_000, cause: 'old' }),
    );
    renderAppAt('/page', features);

    await failedChip();
    expect(calls.site).toBe(1);
  });

  it('is replaced by the update chip when Try again works', async () => {
    let up = false;
    serve({
      site: () => (up ? HttpResponse.json({ schema: 1, releases: [release('2026.12.4')] }) : HttpResponse.error()),
    });
    renderAppAt('/page', features);
    const user = userEvent.setup();

    await user.click(await failedChip());
    up = true;
    await user.click(await screen.findByRole('button', { name: 'Try again' }));

    expect(await chip()).toHaveTextContent('2026.12.4');
    await waitFor(() => expect(noFailedChip()).not.toBeInTheDocument());
    expect(localStorage.getItem('rahdar.update-check-failure')).toBeNull();
  });

  it('stays when Try again fails too', async () => {
    const calls = serve({ site: unreachable });
    renderAppAt('/page', features);
    const user = userEvent.setup();

    await user.click(await failedChip());
    await user.click(await screen.findByRole('button', { name: 'Try again' }));

    await waitFor(() => expect(calls.site).toBe(2));
    expect(await screen.findByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });

  it('yields to a newer release an earlier look found', async () => {
    serve({ site: unreachable });
    localStorage.setItem(
      'rahdar.update-check',
      JSON.stringify({ checkedAt: Date.now() - 25 * 3_600_000, releases: [release('2026.12.2')] }),
    );
    renderAppAt('/page', features);

    expect(await chip()).toHaveTextContent('2026.12.2');
    await settled();
    expect(noFailedChip()).not.toBeInTheDocument();
  });
});
