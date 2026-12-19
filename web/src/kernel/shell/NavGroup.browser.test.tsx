import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import { IconSitemap } from '@tabler/icons-react';
import {
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  RouterProvider,
} from '@tanstack/react-router';

import { axeViolations, Frame, renderThemed, SCHEMES, type Scheme } from '../../test/browser.tsx';
import { NavGroup } from './NavGroup.tsx';
import { NavItem } from './NavItem.tsx';
import { NavToggle } from './NavToggle.tsx';
import { SectionNav, type SectionGroup } from './SectionNav.tsx';
import layout from './RootLayout.module.css';

/**
 * The edge a group heading and its rows share, laid out by Chromium: in the sidebar (rows lead with an icon) and in a
 * section list (no icons), the heading's text starts where the rows' labels do.
 */

const SECTIONS: SectionGroup[] = [
  {
    id: 'access',
    label: 'Access',
    tabs: [
      { id: 'users', title: 'Users', panel: <p>Who can sign in.</p> },
      { id: 'roles', title: 'Roles', panel: <p>Roles.</p> },
    ],
  },
];

/** The sidebar as the shell draws it: the navbar class (which sets the heading's inset) around groups of icon rows. */
function Sidebar({ collapsed = false }: Readonly<{ collapsed?: boolean }>) {
  return (
    <nav id="sidebar" aria-label="Views" className={layout.navbar} style={{ padding: 'var(--mantine-spacing-sm)' }}>
      <NavGroup label="Observe" collapsed={collapsed} sticky>
        <NavItem to="/a" label="Topology" leading={<IconSitemap size={16} />} collapsed={collapsed} />
        <NavItem to="/b" label="Metrics" leading={<IconSitemap size={16} />} collapsed={collapsed} />
      </NavGroup>
      <div className={layout.navFooter} data-collapsed={collapsed || undefined}>
        <NavToggle collapsed={collapsed} onToggle={() => undefined} controls="sidebar" />
      </div>
    </nav>
  );
}

function mount(ui: React.ReactElement, width: number, path = '/a', scheme: Scheme = 'light') {
  const root = createRootRoute();
  const page = createRoute({ getParentRoute: () => root, path: '$', component: () => ui });
  const router = createRouter({
    routeTree: root.addChildren([page]),
    history: createMemoryHistory({ initialEntries: [path] }),
  });
  return renderThemed(
    <Frame width={width} height={600}>
      <RouterProvider router={router} />
    </Frame>,
    scheme,
  );
}

/** A text's own box, not its element's: the element may start at the list's edge and pad its text in. */
function textLeft(element: Element): number {
  const range = document.createRange();
  range.selectNodeContents(element);
  return range.getBoundingClientRect().left;
}

const WIDTHS = [
  ['100%', 264],
  ['200% zoom', 160],
] as const;

describe.each(WIDTHS)('group headings at %s', (_zoom, width) => {
  it('starts the sidebar heading on its rows' + "'" + ' label edge', async () => {
    mount(<Sidebar />, width);
    const nav = await screen.findByRole('navigation', { name: 'Views' });
    const heading = within(nav).getByText('Observe');
    const labels = within(nav)
      .getAllByRole('link')
      .map((link) => textLeft(link.querySelector('span:last-of-type')!));

    expect(Math.abs(textLeft(heading) - labels[0])).toBeLessThanOrEqual(0.5);
    expect(Math.abs(labels[1] - labels[0])).toBeLessThanOrEqual(0.5);
  });

  it('starts a section list heading on its rows' + "'" + ' label edge', async () => {
    mount(<SectionNav label="Sections" groups={SECTIONS} />, width + 400, '/');
    const nav = await screen.findByRole('navigation', { name: 'Sections' });
    const heading = within(nav).getByText('Access');
    const labels = within(nav)
      .getAllByRole('link')
      .map((link) => textLeft(link.querySelector('span')!));

    expect(Math.abs(textLeft(heading) - labels[0])).toBeLessThanOrEqual(0.5);
  });
});

describe.each(SCHEMES)('the sidebar in the %s scheme', (scheme) => {
  it.each([
    ['expanded', false, 264],
    ['on the rail', true, 64],
  ] as const)('has no accessibility violations %s', async (_name, collapsed, width) => {
    const { container } = mount(<Sidebar collapsed={collapsed} />, width, '/a', scheme);
    await screen.findByRole('navigation', { name: 'Views' });
    expect(await axeViolations(container)).toEqual([]);
  });
});

describe('the sidebar surface', () => {
  it.each(SCHEMES)(
    "paints a sticky heading on the sidebar's sunken surface, not the page's, in the %s scheme",
    async (scheme) => {
      mount(<Sidebar />, 264, '/a', scheme);
      const nav = await screen.findByRole('navigation', { name: 'Views' });
      const heading = within(nav).getByText('Observe');
      const paint = (token: string) => {
        const probe = document.createElement('div');
        probe.style.background = `var(${token})`;
        nav.append(probe);
        const colour = getComputedStyle(probe).backgroundColor;
        probe.remove();
        return colour;
      };

      expect(getComputedStyle(heading).backgroundColor).toBe(paint('--as-surface-sunken'));
      expect(paint('--as-surface-sunken')).not.toBe(paint('--as-surface'));
    },
  );
});

describe('the sidebar footer toggle', () => {
  it('shares the rows' + "'" + ' icon and label edges, with a hairline above it', async () => {
    mount(<Sidebar />, 264);
    const nav = await screen.findByRole('navigation', { name: 'Views' });
    const toggle = within(nav).getByRole('button', { name: 'Collapse sidebar' });
    const row = within(nav).getByRole('link', { name: 'Topology' });
    const rowIcon = row.querySelector('span')!.getBoundingClientRect();
    const toggleIcon = toggle.querySelector('svg')!.getBoundingClientRect();
    const rowLabelLeft = textLeft(row.querySelector('span:last-of-type')!);
    const toggleLabelLeft = textLeft(within(toggle).getByText('Collapse sidebar'));

    // The icon's track is the rows': the glyphs are centred on one line.
    expect(Math.abs(toggleIcon.left + toggleIcon.width / 2 - (rowIcon.left + rowIcon.width / 2))).toBeLessThanOrEqual(
      0.5,
    );
    expect(Math.abs(toggleLabelLeft - rowLabelLeft)).toBeLessThanOrEqual(0.5);
    expect(getComputedStyle(toggle.closest('div')!).borderBlockStartWidth).not.toBe('0px');
  });

  it('is icon-only, centred, on the rail', async () => {
    mount(<Sidebar collapsed />, 64);
    const toggle = await screen.findByRole('button', { name: 'Expand sidebar' });
    // The label is not drawn on the rail; the button's name is its aria-label.
    expect(within(toggle).getByText('Expand sidebar')).not.toBeVisible();
    const row = screen.getByRole('link', { name: 'Topology' });
    const rowIcon = row.querySelector('span')!.getBoundingClientRect();
    const toggleIcon = toggle.querySelector('svg')!.getBoundingClientRect();
    expect(Math.abs(toggleIcon.left + toggleIcon.width / 2 - (rowIcon.left + rowIcon.width / 2))).toBeLessThanOrEqual(
      0.5,
    );
  });
});
