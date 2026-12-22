import { describe, expect, it } from 'vitest';
import { userEvent } from 'vitest/browser';
import { screen, within } from '@testing-library/react';
import {
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  RouterProvider,
} from '@tanstack/react-router';

import { axeViolations, Frame, renderThemed, SCHEMES, settle } from '../../test/browser.tsx';
import { NavGroup } from './NavGroup.tsx';
import { NavItem } from './NavItem.tsx';
import { SectionNav, type SectionGroup } from './SectionNav.tsx';

const GROUPS: SectionGroup[] = [
  {
    id: 'access',
    label: 'Access',
    tabs: [
      { id: 'users', title: 'Users', panel: <p>Who can sign in.</p> },
      {
        id: 'roles',
        title: 'Roles and the permissions they carry across every cluster in the installation',
        panel: <p>Roles.</p>,
      },
    ],
  },
  {
    id: 'installation',
    label: 'Installation',
    tabs: Array.from({ length: 24 }, (_, i) => ({ id: `t${i}`, title: `Section ${i}`, panel: <p>Panel {i}.</p> })),
  },
];

/** `above` is the height of what the page holds over its sections: a header, a breadcrumb. */
function page(above = 0) {
  const root = createRootRoute();
  const route = createRoute({
    getParentRoute: () => root,
    path: '/admin',
    component: () => (
      <>
        {above > 0 ? <div style={{ blockSize: above, flexShrink: 0 }} /> : null}
        <SectionNav label="Administration sections" groups={GROUPS} />
      </>
    ),
  });
  return createRouter({
    routeTree: root.addChildren([route]),
    history: createMemoryHistory({ initialEntries: ['/admin'] }),
    // As the application's router is built (app/router.ts).
    scrollRestoration: true,
  });
}

describe('SectionNav in a real browser', () => {
  describe.each(SCHEMES)('in the %s scheme', (scheme) => {
    it('has no accessibility violations', async () => {
      const { container } = renderThemed(
        <Frame width={960} height={600}>
          <RouterProvider router={page()} />
        </Frame>,
        scheme,
      );
      await screen.findByRole('navigation', { name: 'Administration sections' });
      expect(await axeViolations(container)).toEqual([]);
    });
  });

  it('gives the open section the whole width beside the list, however wide the window', async () => {
    const { container } = renderThemed(
      <Frame width={1920} height={800}>
        <RouterProvider router={page()} />
      </Frame>,
      'light',
    );
    await screen.findByRole('navigation', { name: 'Administration sections' });
    const panel = container.querySelector('[data-section-panel]')!;
    // The grid holding the list and the panel: the panel ends where it ends.
    const grid = panel.parentElement!;
    expect(Math.round(panel.getBoundingClientRect().right)).toBe(Math.round(grid.getBoundingClientRect().right));
    expect(panel.getBoundingClientRect().width).toBeGreaterThan(1500);
  });

  it('starts every label and every group heading on one left edge, with whole-row links of one height', async () => {
    renderThemed(
      <Frame width={960} height={600}>
        <RouterProvider router={page()} />
      </Frame>,
      'light',
    );
    const nav = await screen.findByRole('navigation', { name: 'Administration sections' });
    const links = within(nav).getAllByRole('link');
    const headings = ['Access', 'Installation'].map((name) => screen.getByText(name));
    const labelEdges = links.map((link) => link.querySelector('span')!.getBoundingClientRect().left);
    // A heading's text, not its box: the box starts at the list's edge and the padding puts the text on the row's.
    const textLeft = (element: Element) => {
      const range = document.createRange();
      range.selectNodeContents(element);
      return range.getBoundingClientRect().left;
    };
    const headingEdges = headings.map(textLeft);

    expect(new Set([...labelEdges, ...headingEdges].map((edge) => Math.round(edge))).size).toBe(1);
    for (const link of links) {
      const style = getComputedStyle(link);
      expect(style.display).toBe('flex');
      // Chromium's computed value of `justify-content: flex-start` is `flow-start`.
      expect(['flex-start', 'start', 'flow-start']).toContain(style.justifyContent);
      expect(style.textAlign).toBe('start');
      // --as-nav-row-h, 1.875rem: more than the 24 px a target needs (WCAG 2.5.8).
      expect(link.getBoundingClientRect().height).toBe(30);
      expect(link.getBoundingClientRect().width).toBeGreaterThanOrEqual(nav.clientWidth - 24);
    }
    // Sentence case, and a long label is cut with an ellipsis rather than wrapped.
    const long = links.find((link) => link.textContent?.startsWith('Roles'))!;
    expect(getComputedStyle(long.querySelector('span')!).textOverflow).toBe('ellipsis');
  });

  it('scrolls inside itself when taller than the window, its headings sticky, the open row marked', async () => {
    renderThemed(
      <Frame width={960} height={600}>
        <RouterProvider router={page()} />
      </Frame>,
      'light',
    );
    const nav = await screen.findByRole('navigation', { name: 'Administration sections' });
    expect(getComputedStyle(nav).overflowY).toBe('auto');
    expect(getComputedStyle(nav).position).toBe('sticky');
    expect(getComputedStyle(screen.getByText('Installation')).position).toBe('sticky');
    expect(screen.getByRole('link', { name: 'Users' })).toHaveAttribute('aria-current', 'page');
  });

  it('keeps the page where it is over ten section switches, and the list where it was scrolled, with no loader', async () => {
    renderThemed(
      <Frame width={960} height={600}>
        <RouterProvider router={page(300)} />
      </Frame>,
      'light',
    );
    const nav = await screen.findByRole('navigation', { name: 'Administration sections' });
    // The page is taller than the window: scroll it, and the list inside its own box.
    document.documentElement.style.minBlockSize = '2000px';
    window.scrollTo(0, 120);
    nav.scrollTop = 60;
    const page_ = window.scrollY;
    const list = nav.scrollTop;
    expect(page_).toBeGreaterThan(0);

    for (const title of [
      'Users',
      'Section 0',
      'Section 1',
      'Users',
      'Section 2',
      'Section 3',
      'Users',
      'Section 4',
      'Section 5',
      'Users',
    ]) {
      // The DOM's own click: a driven pointer scrolls the target into view first, which is not what is under test.
      within(nav).getByRole('link', { name: title }).click();
      await settle(() => `${window.scrollY}|${screen.queryByRole('link', { current: 'page' })?.textContent}`);
      expect(screen.queryByRole('status')).toBeNull();
    }

    expect(window.scrollY).toBe(page_);
    expect(nav.scrollTop).toBe(list);
    document.documentElement.style.minBlockSize = '';
  });
});

/** The sidebar's own list: rows under headings, tall enough to scroll inside its box. */
function sidebar() {
  const root = createRootRoute();
  const route = createRoute({
    getParentRoute: () => root,
    path: '$',
    component: () => (
      <nav aria-label="Views" style={{ blockSize: 240, overflowY: 'auto' }}>
        {[0, 1, 2].map((group) => (
          <NavGroup key={group} label={`Group ${group}`}>
            {Array.from({ length: 8 }, (_, i) => (
              <NavItem key={i} to={`/g${group}/v${i}`} label={`View ${group}.${i}`} />
            ))}
          </NavGroup>
        ))}
      </nav>
    ),
  });
  return createRouter({
    routeTree: root.addChildren([route]),
    history: createMemoryHistory({ initialEntries: ['/g0/v0'] }),
    scrollRestoration: true,
  });
}

describe('the sidebar in a real browser', () => {
  it('keeps its own scroll over ten view switches, and shows no loader', async () => {
    renderThemed(
      <Frame width={264} height={600}>
        <RouterProvider router={sidebar()} />
      </Frame>,
      'light',
    );
    const nav = await screen.findByRole('navigation', { name: 'Views' });
    nav.scrollTop = 150;
    const scrolled = nav.scrollTop;
    expect(scrolled).toBeGreaterThan(0);

    const rows = within(nav).getAllByRole('link');
    // Rows in view at the scrolled position, switched between ten times.
    const inView = rows.filter((row) => {
      const box = row.getBoundingClientRect();
      const frame = nav.getBoundingClientRect();
      return box.top >= frame.top && box.bottom <= frame.bottom;
    });
    expect(inView.length).toBeGreaterThan(1);
    for (let i = 0; i < 10; i++) {
      await userEvent.click(inView[i % 2]);
      expect(within(nav).queryByRole('status')).toBeNull();
    }

    expect(nav.scrollTop).toBe(scrolled);
    expect(inView[1]).toHaveAttribute('aria-current', 'page');
  });
});
