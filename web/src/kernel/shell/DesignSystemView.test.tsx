import type { ReactElement } from 'react';
import { describe, expect, it } from 'vitest';
import { act, cleanup, render, screen, within } from '@testing-library/react';
import { MantineProvider } from '@mantine/core';
import {
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  RouterProvider,
} from '@tanstack/react-router';

import { UI_DEMOS } from '../../ui/gallery/demos.tsx';
import { GALLERY, parseGallerySearch } from '../../ui/gallery/registry.ts';
import { theme } from '../../theme.ts';
import { DesignSystemView } from './DesignSystemView.tsx';
import { SHELL_DEMOS } from './DesignSystemViewParts.tsx';

const DEMOS: Record<string, Record<string, () => ReactElement>> = { ...UI_DEMOS, ...SHELL_DEMOS };

/** A router with only the design-system route, so the shell's Link and search hooks work and nothing is fetched. */
async function mount(page: () => ReactElement, path: string) {
  const root = createRootRoute();
  const route = createRoute({
    getParentRoute: () => root,
    path: 'design-system',
    component: page,
    validateSearch: parseGallerySearch,
  });
  const router = createRouter({
    routeTree: root.addChildren([route]),
    history: createMemoryHistory({ initialEntries: [path] }),
  });
  await router.load();
  await act(async () => {
    render(
      <MantineProvider theme={theme}>
        <RouterProvider router={router} />
      </MantineProvider>,
    );
  });
}

describe('the design-system page', () => {
  it('renders every state of every part without an API', async () => {
    const failures: string[] = [];
    for (const part of GALLERY) {
      for (const state of part.states) {
        const Demo = DEMOS[part.id]?.[state.id];
        if (!Demo) {
          failures.push(`${part.id}/${state.id}: no demo`);
          continue;
        }
        try {
          await mount(Demo, '/design-system');
          expect(document.body.textContent?.length ?? 0).toBeGreaterThan(0);
        } catch (error) {
          failures.push(`${part.id}/${state.id}: ${String(error)}`);
        }
        cleanup();
      }
    }
    expect(failures).toEqual([]);
  }, 120_000);

  it('opens the part and the state held in the address', async () => {
    await mount(DesignSystemView, '/design-system?part=stat&state=zero');
    expect(await screen.findByRole('heading', { level: 1, name: 'Design system' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: 'Stat' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'A real zero' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('link', { name: 'Stat' })).toHaveAttribute('aria-current', 'page');
  });

  it.each(['freshness-mark', 'freshness-banner', 'public-layout', 'nav-group'])(
    'shows %s with its heading and every state listed',
    async (id) => {
      const part = GALLERY.find((candidate) => candidate.id === id)!;
      await mount(DesignSystemView, `/design-system?part=${id}`);

      expect(await screen.findByRole('heading', { level: 2, name: part.title })).toBeInTheDocument();
      const states = screen.getByRole('navigation', { name: `States of ${part.title}` });
      expect(
        within(states)
          .getAllByRole('link')
          .map((link) => link.textContent),
      ).toEqual(part.states.map((state) => state.label));
    },
  );

  it('shows the freshness mark in each of its five states and the banner in each of its three', () => {
    expect(GALLERY.find((part) => part.id === 'freshness-mark')?.states.map((state) => state.label)).toEqual([
      'Live',
      'Polling',
      'Reconnecting',
      'Offline',
      'Paused',
    ]);
    expect(GALLERY.find((part) => part.id === 'freshness-banner')?.states.map((state) => state.label)).toEqual([
      'Offline',
      'Reconnecting',
      'Paused',
    ]);
    expect(GALLERY.find((part) => part.id === 'nav-group')?.states.map((state) => state.id)).toContain('sidebar');
  });

  it('opens the first part and state for an unknown address', async () => {
    await mount(DesignSystemView, '/design-system?part=nope&state=nope');
    expect(await screen.findByRole('heading', { level: 2, name: GALLERY[0].title })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: GALLERY[0].states[0].label })).toHaveAttribute('aria-current', 'page');
  });
});
