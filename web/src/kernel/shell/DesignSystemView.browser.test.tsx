import type { ReactElement } from 'react';
import { describe, expect, it } from 'vitest';
import { act, cleanup, render } from '@testing-library/react';
import { DEFAULT_THEME, mergeMantineTheme } from '@mantine/core';
import {
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  RouterProvider,
} from '@tanstack/react-router';

import { theme } from '../../theme.ts';
import { GALLERY, parseGallerySearch } from '../../ui/gallery/registry.ts';
import { axeViolations, contentWidth, Frame, frameOf, SCHEMES, settle, Themed } from '../../test/browser.tsx';
import { DesignSystemView } from './DesignSystemView.tsx';

/** The two windows the sweep photographs: the desktop width, and the 200% zoom layout viewport (WCAG 1.4.10). */
const WINDOWS = [1280, 640] as const;

/** The shell's content width: below the full sidebar's room the sidebar stays a rail (`forced` in `RootLayout`). */
function pageWidth(windowWidth: number): number {
  const { navW, navRailW } = mergeMantineTheme(DEFAULT_THEME, theme).other.layout as { navW: number; navRailW: number };
  return contentWidth(windowWidth) + (windowWidth < 1024 ? navW - navRailW : 0);
}

/** A router with only the design-system route, so the page's own links and search hooks work and nothing is fetched. */
async function mount(path: string, scheme: (typeof SCHEMES)[number], width: number) {
  const root = createRootRoute();
  const route = createRoute({
    getParentRoute: () => root,
    path: 'design-system',
    component: DesignSystemView,
    validateSearch: parseGallerySearch,
  });
  const router = createRouter({
    routeTree: root.addChildren([route]),
    history: createMemoryHistory({ initialEntries: [path] }),
  });
  await router.load();
  let container!: HTMLElement;
  await act(async () => {
    const ui: ReactElement = (
      <Themed scheme={scheme}>
        <Frame width={width} height={900}>
          <RouterProvider router={router} />
        </Frame>
      </Themed>
    );
    container = render(ui).container;
  });
  return container;
}

describe('the design-system page, every part in every state', () => {
  describe.each(WINDOWS)('in a %i px window', (windowWidth) => {
    it.each(SCHEMES)(
      'has no violation, no sideways scroll and one h1 in the %s scheme',
      async (scheme) => {
        const failures: string[] = [];
        for (const part of GALLERY) {
          for (const state of part.states) {
            const id = `${part.id}/${state.id}`;
            const container = await mount(
              `/design-system?part=${part.id}&state=${state.id}`,
              scheme,
              pageWidth(windowWidth),
            );
            await settle(() => String(document.body.scrollHeight));
            const frame = frameOf(container);
            if (frame.scrollWidth > frame.clientWidth) {
              failures.push(`${id}: scrolls sideways (${frame.scrollWidth} > ${frame.clientWidth})`);
            }
            // A specimen may show a heading of its own (the page header and the type scale do); the page has one.
            const h1 = [...document.querySelectorAll('h1')].filter((el) => !el.closest('[data-part]')).length;
            if (h1 !== 1) failures.push(`${id}: ${h1} page h1 elements`);
            // An enter transition still running on a slow machine can read as a contrast fault: look once more.
            let found = await axeViolations(document.body);
            if (found.length) {
              await new Promise((done) => setTimeout(done, 400));
              found = await axeViolations(document.body);
            }
            for (const violation of found) failures.push(`${id}: ${violation}`);
            cleanup();
          }
        }
        expect(failures).toEqual([]);
      },
      300_000,
    );
  });
});
