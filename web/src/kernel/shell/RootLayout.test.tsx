import type { ReactNode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { FeatureProvider } from '../FeatureProvider.tsx';
import { useFeatures } from '../features.ts';
import { CONTRACT, defineFeature } from '../feature.ts';
import { ARTEMIS_SYSTEM } from '../../test/wire.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { manifestHandler } from '../../test/manifest.ts';
import { server } from '../../test/setup.ts';
import { paged } from '../api/paging.ts';

const navigate = vi.fn();
// Where the mocked router says the address is; a cluster's view unless a test moves it.
const place = vi.hoisted(() => ({ pathname: '/clusters/c1/subscriptions', clusterId: 'c1' as string | undefined }));

// The routed view is a page: its header draws the breadcrumb above its h1.
vi.mock('@tanstack/react-router', async (importOriginal) => {
  const { PageHeader } = await import('../../ui/PageHeader.tsx');
  return {
    ...(await importOriginal<typeof import('@tanstack/react-router')>()),
    useParams: () => (place.clusterId ? { clusterId: place.clusterId } : {}),
    useNavigate: () => navigate,
    useLocation: () => ({ pathname: place.pathname, search: {} }),
    Outlet: () => <PageHeader title="Page" />,
    Link: ({
      to,
      children,
      className,
      'aria-label': ariaLabel,
      'aria-current': ariaCurrent,
    }: {
      to: string;
      children?: ReactNode;
      className?: string;
      'aria-label'?: string;
      'aria-current'?: 'page';
    }) => (
      <a href={to} className={className} aria-label={ariaLabel} aria-current={ariaCurrent}>
        {children}
      </a>
    ),
  };
});

const { RootLayout } = await import('./RootLayout.tsx');

// CommandPalette (mounted by RootLayout) always queries a subscriptions endpoint,
// even with no active cluster — a pre-existing behavior, not introduced here.
function mockEmptySubscriptions() {
  server.use(
    http.get(/\/api\/v1\/clusters\/.*\/subscriptions/, () =>
      HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 50 }),
    ),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    // The cluster switcher groups clusters by environment (authorization spec).
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    // The command palette lists the views of the installation's enabled features.
    manifestHandler(),
  );
}

// RootLayout gates its shell behind `/auth/me` (identity-and-sessions spec).
function mockAuthenticated() {
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'test-user',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
  );
}

describe('RootLayout sidebar collapse', () => {
  afterEach(() => navigate.mockClear());

  it('persists the collapse toggle to localStorage and restores it on remount without a flash', async () => {
    mockAuthenticated();
    mockEmptySubscriptions();
    server.use(http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))));
    const user = userEvent.setup();
    localStorage.removeItem('as:nav:collapsed');

    const { unmount } = renderWithProviders(<RootLayout />);
    const toggle = await screen.findByRole('button', { name: 'Collapse sidebar' });
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    await user.click(toggle);

    expect(localStorage.getItem('as:nav:collapsed')).toBe('true');
    unmount();

    renderWithProviders(<RootLayout />);
    expect(await screen.findByRole('button', { name: 'Expand sidebar' })).toBeInTheDocument();
  });

  it('keeps the cluster switcher in the header, named, whether the sidebar is on the rail or not', async () => {
    mockAuthenticated();
    mockEmptySubscriptions();
    server.use(
      http.get('*/api/v1/clusters', () =>
        HttpResponse.json(paged([{ id: 'c1', name: 'prod-emea', system: ARTEMIS_SYSTEM, health: 'OK', nodeCount: 3 }])),
      ),
    );
    localStorage.setItem('as:nav:collapsed', 'true');
    renderWithProviders(<RootLayout />);

    // The place is the header's, so the rail holds no cluster control.
    const trigger = await screen.findByRole('button', {
      name: /^Cluster prod-emea, 3 nodes, Healthy\. Switch cluster/,
    });
    expect(within(screen.getByRole('banner')).getByRole('button', { name: trigger.getAttribute('aria-label')! })).toBe(
      trigger,
    );
    expect(
      within(screen.getByRole('navigation', { name: 'Cluster views' })).queryByRole('button', {
        name: /Switch cluster/,
      }),
    ).toBeNull();
  });
});

describe('RootLayout landmarks', () => {
  it('draws the header before the sidebar and the page, with a plugin panel above the views in the sidebar', async () => {
    mockAuthenticated();
    mockEmptySubscriptions();
    server.use(http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))));
    const panel = defineFeature({
      contract: CONTRACT,
      id: 'acme-panel',
      slots: { 'shell.navbar': [{ id: 'acme-panel.panel', order: 1, Component: () => <p>Plugin panel</p> }] },
    });
    // The composed features, and one more that contributes a panel of its own to the sidebar.
    function WithPanel() {
      return (
        <FeatureProvider features={[...useFeatures(), panel]}>
          <RootLayout />
        </FeatureProvider>
      );
    }
    renderWithProviders(<WithPanel />);

    const banner = await screen.findByRole('banner');
    const sidebar = screen
      .getByRole('navigation', { name: 'Cluster views' })
      .closest('nav[id="as-navbar"]') as HTMLElement;
    const main = screen.getByRole('main');
    expect(banner.compareDocumentPosition(sidebar) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(sidebar.compareDocumentPosition(main) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    // The plugin's panel is inside the sidebar, above the cluster's views.
    const contributed = within(sidebar).getByText('Plugin panel');
    expect(
      contributed.compareDocumentPosition(within(sidebar).getByRole('navigation', { name: 'Cluster views' })) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
  });
});

describe('RootLayout in a narrow window', () => {
  const originalMatchMedia = window.matchMedia;
  afterEach(() => {
    window.matchMedia = originalMatchMedia;
    navigate.mockClear();
  });

  /** A window narrower than 64rem, whatever its size in CSS pixels: the threshold follows zoom. */
  function narrowWindow() {
    window.matchMedia = ((query: string) => ({
      ...originalMatchMedia(query),
      matches: query === '(width < 64rem)',
    })) as typeof window.matchMedia;
  }

  it('shows the icon rail whatever was chosen, and says why the toggle does nothing', async () => {
    mockAuthenticated();
    mockEmptySubscriptions();
    server.use(
      http.get('*/api/v1/clusters', () =>
        HttpResponse.json(paged([{ id: 'c1', name: 'prod-emea', system: ARTEMIS_SYSTEM, health: 'OK', nodeCount: 3 }])),
      ),
    );
    localStorage.setItem('as:nav:collapsed', 'false');
    narrowWindow();
    const user = userEvent.setup();
    renderWithProviders(<RootLayout />);

    // Not `disabled`: it keeps its focus, so the reason is reachable by keyboard.
    const toggle = await screen.findByRole('button', { name: 'Sidebar stays collapsed in a narrow window' });
    expect(toggle).toHaveAttribute('aria-disabled', 'true');
    expect(toggle).toBeEnabled();
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(
      await screen.findByRole('button', { name: /^Cluster prod-emea, 3 nodes, Healthy\. Switch cluster/ }),
    ).toBeInTheDocument();
    // The viewer's own choice is kept for when the window is wide again.
    expect(localStorage.getItem('as:nav:collapsed')).toBe('false');
  });
});

describe('RootLayout user menu', () => {
  afterEach(() => navigate.mockClear());

  it('shows the username and logs out', async () => {
    mockAuthenticated();
    mockEmptySubscriptions();
    server.use(
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
      http.post('*/api/v1/auth/logout', () => new HttpResponse(null, { status: 204 })),
    );
    const user = userEvent.setup();
    renderWithProviders(<RootLayout />);

    await user.click(await screen.findByRole('button', { name: 'User menu' }));
    expect(await screen.findByText('test-user')).toBeInTheDocument();

    await user.click(await screen.findByText('Log out'));

    await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith({ to: '/login' }));
  });

  it('hides the Administration entry for a non-admin user', async () => {
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u2',
          username: 'viewer',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['cluster:read'] }],
        }),
      ),
    );
    mockEmptySubscriptions();
    server.use(http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))));
    const user = userEvent.setup();
    renderWithProviders(<RootLayout />);

    await user.click(await screen.findByRole('button', { name: 'User menu' }));
    expect(await screen.findByText('viewer')).toBeInTheDocument();
    expect(screen.queryByText('Administration')).not.toBeInTheDocument();
  });
});

describe('RootLayout second-factor enrolment', () => {
  afterEach(() => navigate.mockClear());

  const meWith = (over: object) =>
    server.use(
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u1',
          username: 'admin',
          mustChangePassword: false,
          secondFactorEnrolmentRequired: false,
          grants: [],
          ...over,
        }),
      ),
    );

  it('sends a session whose role requires a second factor to enrol one, and shows no shell', async () => {
    meWith({ secondFactorEnrolmentRequired: true });
    mockEmptySubscriptions();
    renderWithProviders(<RootLayout />);

    await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith({ to: '/enrol-second-factor' }));
    expect(screen.queryByRole('button', { name: 'User menu' })).not.toBeInTheDocument();
  });

  it('asks for the new password first when both are due', async () => {
    meWith({ secondFactorEnrolmentRequired: true, mustChangePassword: true });
    mockEmptySubscriptions();
    renderWithProviders(<RootLayout />);

    await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith({ to: '/change-password' }));
    expect(navigate).not.toHaveBeenCalledWith({ to: '/enrol-second-factor' });
  });
});

describe('RootLayout break-glass banner', () => {
  it('says in words, on every page, that approval checks are bypassed while break-glass is on', async () => {
    mockAuthenticated();
    mockEmptySubscriptions();
    server.use(
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/gate/status', () =>
        HttpResponse.json({ armed: true, providerId: 'acme', attached: true, breakGlass: true }),
      ),
    );
    renderWithProviders(<RootLayout />);

    const banner = await screen.findByRole('alert');
    expect(banner).toHaveTextContent('Break-glass is on');
    expect(banner).toHaveTextContent(
      "Approval checks are bypassed by the deployment's break-glass setting. Every bypassed operation is audited.",
    );
    expect(screen.queryByRole('button', { name: /dismiss|close/i })).not.toBeInTheDocument();
  });

  it('shows no banner while break-glass is off', async () => {
    mockAuthenticated();
    mockEmptySubscriptions();
    server.use(http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))));
    renderWithProviders(<RootLayout />);

    expect(await screen.findByRole('button', { name: 'User menu' })).toBeInTheDocument();
    expect(screen.queryByText('Break-glass is on')).not.toBeInTheDocument();
  });
});

describe('RootLayout on an estate page', () => {
  afterEach(() => {
    place.pathname = '/clusters/c1/subscriptions';
    place.clusterId = 'c1';
    localStorage.removeItem('as:last-place');
  });

  function outside(pathname: string) {
    place.pathname = pathname;
    place.clusterId = undefined;
    mockAuthenticated();
    mockEmptySubscriptions();
    server.use(http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))));
  }

  it('shows the estate sidebar, with no cluster views, and the trail from the estate', async () => {
    outside('/inbox');
    renderWithProviders(<RootLayout />);

    const estate = await screen.findByRole('navigation', { name: 'Estate' });
    expect(screen.getByRole('button', { name: 'Collapse sidebar' })).toBeInTheDocument();
    expect(screen.queryByRole('navigation', { name: 'Cluster views' })).not.toBeInTheDocument();
    expect(within(estate).getByRole('group', { name: 'Activity' })).toBeInTheDocument();
    const trail = screen.getByRole('navigation', { name: 'Breadcrumb' });
    expect(within(trail).getByRole('link', { name: 'Estate' })).toHaveAttribute('href', '/');
    expect(within(trail).getByText('Inbox')).toHaveAttribute('aria-current', 'page');
    expect(screen.queryByRole('navigation', { name: 'Where you are' })).not.toBeInTheDocument();
  });

  it('takes the brand to the estate, wherever the operator last was', async () => {
    localStorage.setItem(
      'as:last-place',
      JSON.stringify({
        clusterId: 'c1',
        clusterName: 'prod-emea',
        label: 'Subscriptions',
        to: '/clusters/c1/subscriptions',
        search: {},
      }),
    );
    outside('/admin');
    renderWithProviders(<RootLayout />);

    await screen.findByRole('navigation', { name: 'Estate' });
    expect(screen.getByRole('banner').querySelector('a')).toHaveAttribute('href', '/');
    // Named by the product itself, so it has a name at 200% zoom where the visible text is not drawn.
    expect(within(screen.getByRole('banner')).getByRole('link', { name: 'Rahdar' })).toHaveAttribute('href', '/');
  });

  it("records an estate page for the palette's Recent group, apart from any cluster's", async () => {
    localStorage.removeItem('as:recents:estate');
    localStorage.removeItem('as:recents:c1');
    outside('/inbox');
    renderWithProviders(<RootLayout />);

    await screen.findByRole('navigation', { name: 'Estate' });
    await vi.waitFor(() => {
      const recents = JSON.parse(localStorage.getItem('as:recents:estate') ?? '[]') as {
        label: string;
        kind: string;
      }[];
      expect(recents[0]).toMatchObject({ label: 'Inbox', kind: 'Estate · Activity' });
    });
    expect(localStorage.getItem('as:recents:c1')).toBeNull();
  });

  it('says "All clusters" in the header, and the estate sidebar holds no switcher and starts with Overview', async () => {
    outside('/inbox');
    renderWithProviders(<RootLayout />);

    const estate = await screen.findByRole('navigation', { name: 'Estate' });
    expect(
      await within(screen.getByRole('banner')).findByRole('button', { name: 'All clusters. Switch cluster' }),
    ).toBeVisible();
    expect(within(estate).queryByRole('button', { name: /Switch cluster/ })).toBeNull();
    expect(within(estate).getAllByRole('group')[0]).toHaveAccessibleName('Overview');
  });

  it('keeps the cluster sidebar on a cluster page, with no estate entries', async () => {
    mockAuthenticated();
    mockEmptySubscriptions();
    server.use(http.get('*/api/v1/clusters', () => HttpResponse.json(paged([]))));
    renderWithProviders(<RootLayout />);

    expect(await screen.findByRole('button', { name: 'Collapse sidebar' })).toBeInTheDocument();
    expect(screen.queryByRole('navigation', { name: 'Estate' })).not.toBeInTheDocument();
  });
});
