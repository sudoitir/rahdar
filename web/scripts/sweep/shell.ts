/**
 * The shell's states for the screenshot sweep (ADR-0270): the header's context switcher, the cluster's notices, the
 * sidebar, the freshness mark and banner, the palette, the shortcuts list, the pages that are missing something, and
 * the signed-out screens. A state the seed does not reach (a degraded cluster, a stream that never connects, a refused
 * code) is made by answering the page's own requests with a stated body, on the real page, so it is captured in every
 * width and scheme with the checks of a plain capture. Every capture of the matrix in the change's design.md has a scene
 * here; the design-system page's entries are captured by `designSystem.ts`.
 */
import type { Page, Route } from '@playwright/test';

import type { RouteSpec, Scene } from './routes.ts';

type Json = Record<string, unknown>;

const envelope = (data: unknown[]) => ({ data, count: data.length, page: 1, pageSize: 500, hasNext: false });
const problem = (status: number, slug: string, title: string, detail?: string) => ({
  status,
  contentType: 'application/problem+json',
  json: { type: `https://rahdar.dev/problems/${slug}`, title, detail, status },
});

/** The seeded cluster's id, read from the address the page is on. */
const clusterOf = (page: Page) => new URL(page.url()).pathname.split('/')[2] ?? '';

const CLUSTER_DETAIL = (url: URL) => /^\/api\/v1\/clusters\/[^/]+$/.test(url.pathname);
const CLUSTER_LIST = (url: URL) => url.pathname === '/api/v1/clusters';
const STREAM = (url: URL) => url.pathname === '/api/v1/stream';

/** Answers every GET of `match` with the real answer, changed by `change`. */
async function patched(page: Page, match: (url: URL) => boolean, change: (body: Json) => Json) {
  await page.route(match, async (route) => {
    if (route.request().method() !== 'GET') return route.fallback();
    const response = await route.fetch();
    return route.fulfill({ response, json: change((await response.json()) as Json) });
  });
}

/** Opens the page again, so what was stubbed is read, and lets the first paint and a poll settle. */
async function reopen(page: Page, settle = 900) {
  await page.reload();
  await page.waitForTimeout(settle);
}

const environments = [
  { id: 'sweep-environment-production', name: 'Production', colour: '#b3541e', sortOrder: 1 },
  { id: 'sweep-environment-staging', name: 'Staging', colour: '#2f6f8f', sortOrder: 2 },
];

/** The estate's clusters as they are, in two environments, the first degraded and the second critical. */
async function mixedEstate(page: Page) {
  await page.route(
    (url) => url.pathname === '/api/v1/environments',
    (route) =>
      route.request().method() === 'GET' ? route.fulfill({ json: envelope(environments) }) : route.fallback(),
  );
  await patched(page, CLUSTER_LIST, (body) => ({
    ...body,
    data: (body.data as Json[]).map((cluster, i) => ({
      ...cluster,
      environmentId: environments[i % 2].id,
      health: ['DEGRADED', 'CRITICAL'][i] ?? cluster.health,
    })),
  }));
}

const switcher = (page: Page) => page.getByRole('button', { name: /Switch cluster/ });
const openSwitcher = async (page: Page) => {
  await switcher(page).click();
  await page.getByRole('listbox', { name: 'Clusters' }).waitFor();
  await page.waitForTimeout(300);
};

/** The header's switcher on an estate page, in the states of the matrix's first two rows. */
const ESTATE_SWITCHER: Scene[] = [
  { id: 'switcher-menu', act: openSwitcher },
  {
    id: 'switcher-environments',
    act: async (page) => {
      await mixedEstate(page);
      await reopen(page);
      await openSwitcher(page);
    },
  },
  {
    id: 'switcher-no-match',
    act: async (page) => {
      await openSwitcher(page);
      await page.getByRole('textbox', { name: 'Search clusters' }).fill('zz-nothing-matches');
      await page.waitForTimeout(300);
    },
  },
  {
    id: 'switcher-failed',
    expectedStatus: [503],
    act: async (page) => {
      await page.route(CLUSTER_LIST, (route) =>
        route.request().method() === 'GET'
          ? route.fulfill(problem(503, 'unavailable', 'Unavailable', 'The clusters could not be read.'))
          : route.fallback(),
      );
      await reopen(page, 1500);
      await switcher(page).click();
      await page.waitForTimeout(300);
    },
  },
  {
    // From the estate through the switcher: one paint, with no shift of what is under the header.
    id: 'enter-cluster',
    act: async (page) => {
      await openSwitcher(page);
      // The search has focus and the cursor is on "All clusters": one step down is the first cluster.
      await page.keyboard.press('ArrowDown');
      await page.keyboard.press('Enter');
      await page.waitForTimeout(1200);
    },
  },
];

/** The open cluster's health in the clusters list too, so every place that reads it says the same. */
async function healthInList(page: Page, health: string) {
  await patched(page, CLUSTER_LIST, (body) => ({
    ...body,
    data: (body.data as Json[]).map((cluster) => (cluster.id === clusterOf(page) ? { ...cluster, health } : cluster)),
  }));
}

/** The header's place on a cluster page, in the states of the matrix's second row. */
const CLUSTER_NOTICES: Scene[] = [
  {
    id: 'degraded',
    act: async (page) => {
      await healthInList(page, 'DEGRADED');
      await patched(page, CLUSTER_DETAIL, (detail) => ({
        ...detail,
        health: {
          ...(detail.health as Json),
          level: 'DEGRADED',
          splitBrain: 'NONE',
          notes: [
            'artemis-secondary has not answered since 14:02:11.',
            'A managed endpoint is stopped or unreachable.',
          ],
        },
      }));
      await reopen(page);
    },
  },
  {
    id: 'split-brain',
    act: async (page) => {
      await healthInList(page, 'CRITICAL');
      await patched(page, CLUSTER_DETAIL, (detail) => ({
        ...detail,
        health: {
          ...(detail.health as Json),
          level: 'CRITICAL',
          splitBrain: 'CRITICAL',
          notes: ['Both nodes of the pair are serving: artemis-primary and artemis-backup.'],
        },
      }));
      await reopen(page);
    },
  },
  {
    id: 'stale-features',
    act: async (page) => {
      await patched(page, CLUSTER_DETAIL, (detail) => ({
        ...detail,
        features: { ...(detail.features as Json), stale: true, assessedAt: '2026-01-01T14:02:11Z' },
      }));
      await reopen(page);
    },
  },
  {
    id: 'long-names',
    act: async (page) => {
      await page.route(
        (url) => url.pathname === '/api/v1/environments',
        (route) =>
          route.request().method() === 'GET'
            ? route.fulfill({
                json: envelope([
                  {
                    id: 'sweep-environment-long',
                    name: 'Production in the western region',
                    colour: '#b3541e',
                    sortOrder: 1,
                  },
                ]),
              })
            : route.fallback(),
      );
      const rename = (cluster: Json) => ({
        ...cluster,
        name: 'orders-and-fulfilment-west-europe-primary-with-a-name-long-enough-to-be-clipped',
        environmentId: 'sweep-environment-long',
      });
      await patched(page, CLUSTER_LIST, (body) => ({
        ...body,
        data: (body.data as Json[]).map((cluster) => (cluster.id === clusterOf(page) ? rename(cluster) : cluster)),
      }));
      await patched(page, CLUSTER_DETAIL, rename);
      await reopen(page);
    },
  },
  {
    // The clusters request is held: the box keeps its place and size, and the inline loader shows after 150 ms.
    id: 'switcher-loading',
    loading: true,
    act: async (page) => {
      await page.route(CLUSTER_LIST, () => undefined);
      await page.reload();
      await page.waitForTimeout(600);
    },
  },
];

/** The sidebar and the page's section list. */
const SIDEBAR: Scene[] = [
  {
    // The sidebar's own toggle is named for what it does ("Collapse sidebar", "Expand sidebar", or, where the window
    // forces the rail, why it does nothing): it is pressed only when it would collapse the sidebar.
    id: 'rail',
    act: async (page) => {
      const collapse = page.getByRole('button', { name: 'Collapse sidebar' });
      if (await collapse.isVisible()) await collapse.click();
      await page.waitForTimeout(300);
    },
  },
  {
    id: 'toggle-focused',
    act: async (page) => {
      await page.getByRole('button', { name: /(collapse|expand) sidebar|sidebar stays collapsed/i }).focus();
      await page.waitForTimeout(200);
    },
  },
];

/** The freshness mark and the banner, in the states of the matrix's freshness row. */
const FRESHNESS: Scene[] = [
  {
    id: 'mark-tooltip',
    act: async (page) => {
      await page.getByRole('group', { name: /^Data / }).focus();
      await page.waitForTimeout(600);
    },
  },
  {
    // Inside the grace: the stream is connecting, and nothing is said yet.
    id: 'reconnecting-inside-grace',
    loading: true,
    act: async (page) => {
      await page.route(STREAM, () => undefined);
      await page.reload();
      await page.waitForTimeout(1500);
    },
  },
  {
    id: 'reconnecting-banner',
    changesLayout: 'the freshness banner arrives with the state the scene provokes (ADR-0270)',
    loading: true,
    act: async (page) => {
      await page.route(STREAM, () => undefined);
      await page.reload();
      await page.waitForTimeout(5000);
    },
  },
  {
    id: 'offline',
    changesLayout: 'the freshness banner arrives with the state the scene provokes (ADR-0270)',
    expectedStatus: [503],
    act: async (page) => {
      await page.route(STREAM, (route) => route.fulfill({ status: 503, body: '' }));
      await reopen(page, 5500);
    },
  },
  {
    id: 'offline-retry-busy',
    changesLayout: 'the freshness banner arrives with the state the scene provokes (ADR-0270)',
    expectedStatus: [503],
    loading: true,
    act: async (page) => {
      await page.route(STREAM, (route) => route.fulfill({ status: 503, body: '' }));
      await reopen(page, 5500);
      await page.route(CLUSTER_DETAIL, () => undefined);
      await page.getByRole('button', { name: 'Retry now' }).click();
      await page.waitForTimeout(500);
    },
  },
  {
    id: 'paused',
    act: async (page) => {
      await page.getByRole('button', { name: 'Pause auto-refresh' }).click();
      await page.waitForTimeout(500);
    },
  },
];

const openPalette = async (page: Page, query?: string) => {
  await page.keyboard.press('Control+K');
  const search = page.getByPlaceholder(/Jump to a view/);
  await search.waitFor();
  if (query !== undefined) await search.fill(query);
  await page.waitForTimeout(500);
};

/** The palette: what it lists, and where it finds a feature the cluster cannot do. */
const PALETTE: Scene[] = [
  { id: 'palette-empty', act: (page) => openPalette(page) },
  { id: 'palette-view-and-hidden', act: (page) => openPalette(page, 'sche') },
  { id: 'palette-hidden-only', act: (page) => openPalette(page, 'schemas') },
  { id: 'palette-nothing-one', act: (page) => openPalette(page, 'z') },
  { id: 'palette-nothing-three', act: (page) => openPalette(page, 'zzz') },
];

/** The shortcuts list, in a cluster and on the estate. */
const SHORTCUTS: Scene[] = [
  {
    id: 'shortcuts',
    act: async (page) => {
      await page.getByRole('button', { name: 'Keyboard shortcuts' }).click();
      await page.getByRole('dialog', { name: 'Keyboard shortcuts' }).waitFor();
      await page.waitForTimeout(300);
    },
  },
  {
    id: 'shortcuts-single-key-off',
    act: async (page) => {
      await page.getByRole('button', { name: 'Keyboard shortcuts' }).click();
      await page.getByLabel(/Single-key shortcuts/).uncheck({ force: true });
      await page.waitForTimeout(300);
      await page.evaluate("localStorage.setItem('as:shortcuts', 'on')");
    },
  },
];

const fill = async (page: Page, password = 'not-the-password') => {
  await page.getByLabel(/Username/).fill('sweep-user');
  await page.getByLabel(/Password/).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.waitForTimeout(700);
};

const loginAnswer = (page: Page, status: number, body: Json) =>
  page.route('**/api/v1/auth/login', (route) =>
    route.request().method() === 'POST' ? route.fulfill({ status, json: body }) : route.fallback(),
  );

const SECOND_STEP = {
  status: 'SECOND_FACTOR_REQUIRED',
  me: null,
  methods: ['TOTP', 'RECOVERY_CODE'],
  trustDeviceDays: 30,
};

/** A sign-in whose password is right and whose account has a second factor. */
const toSecondFactor = async (page: Page) => {
  await fill(page);
  await page.getByLabel('Code from your authenticator app').waitFor();
};

const refuseCode = (page: Page, status: number, slug: string) =>
  page.route('**/api/v1/auth/second-factor', (route) =>
    route.request().method() === 'POST' ? route.fulfill(problem(status, slug, slug)) : route.fallback(),
  );

// By path: the list is read with its paging in the query, which a glob on the bare path would not match.
const providers = (page: Page, route: (r: Route) => Promise<void>) =>
  page.route((url) => url.pathname === '/api/v1/auth/providers', route);

export const SHELL_ROUTES: RouteSpec[] = [
  // The header on an estate page: "All clusters" and the switcher's states.
  {
    area: 'shell',
    id: 'header-estate',
    path: '/',
    scenes: [...ESTATE_SWITCHER, ...SHORTCUTS, ...PALETTE.slice(0, 1)],
    expectedStatus: [503],
  },
  {
    area: 'shell',
    id: 'header-estate-reader',
    path: '/',
    auth: 'reader',
    scenes: [{ id: 'switcher-menu', act: openSwitcher }],
  },
  // The estate sidebar, expanded (the default) and on the rail.
  { area: 'shell', id: 'sidebar-estate', path: '/inbox', scenes: SIDEBAR },
  // A cluster's header notices, its sidebar and its freshness states.
  {
    area: 'shell',
    id: 'header-cluster',
    path: '/clusters/:cluster/topology',
    scenes: [...CLUSTER_NOTICES, ...SIDEBAR, ...FRESHNESS, ...PALETTE, ...SHORTCUTS],
  },
  {
    area: 'shell',
    id: 'palette-cluster-reader',
    path: '/clusters/:cluster/topology',
    auth: 'reader',
    scenes: [
      {
        // The reader is denied reading messages on this cluster, so Transfers is listed and disabled with its reason.
        id: 'palette-no-permission',
        act: async (page) => {
          await patched(
            page,
            (url) => url.pathname === '/api/v1/me/access',
            (access) => ({
              ...access,
              permissions: (access.permissions as string[]).filter((p) => p !== 'message:read'),
              anywhere: ((access.anywhere as unknown[] | undefined) ?? []).filter((p) => p !== 'message:read'),
            }),
          );
          await reopen(page);
          // The shortcut is the app's once it has painted.
          await page.getByRole('heading', { level: 1 }).waitFor();
          await openPalette(page, 'transfers');
        },
      },
    ],
  },
  // A long list of sections, scrolled, its heading sticky; and the section list with its labels on the headings' edge.
  {
    area: 'shell',
    id: 'sections-scrolled',
    path: '/admin',
    scenes: [
      {
        id: 'scrolled',
        act: async (page) => {
          await page
            .locator('nav[aria-label$="sections"]')
            .first()
            .evaluate((nav: { scrollTop: number }) => {
              nav.scrollTop = 240;
            });
          await page.waitForTimeout(300);
        },
      },
    ],
  },
  {
    area: 'shell',
    id: 'cluster-settings-supported-features-edge',
    path: '/clusters/:cluster/settings?tab=supported-features',
  },
  // Pages that are missing something.
  { area: 'shell', id: 'not-found', path: '/no-such-page' },
  {
    area: 'shell',
    id: 'route-error-api',
    path: '/clusters/:cluster/topology',
    expectedStatus: [500],
    // The router logs what its error boundary caught, which is the failure the scene puts there on purpose.
    expectedConsoleErrors: ['ApiError: The cluster could not be read'],
    stub: async (page) => {
      await page.route(CLUSTER_DETAIL, (route) =>
        route.request().method() === 'GET'
          ? route.fulfill(problem(500, 'internal-error', 'Internal error', 'The cluster could not be read.'))
          : route.fallback(),
      );
    },
  },
  {
    area: 'shell',
    id: 'route-error-defect',
    path: '/clusters/:cluster/topology',
    expectedConsoleErrors: ['TypeError'],
    stub: async (page) => {
      // A body the page cannot read: the view stops, which is a defect and not a failed request.
      await page.route(CLUSTER_DETAIL, (route) =>
        route.request().method() === 'GET' ? route.fulfill({ json: null }) : route.fallback(),
      );
    },
  },
  { area: 'shell', id: 'feature-not-applicable', path: '/clusters/:cluster/kafka/schemas' },
  {
    area: 'shell',
    id: 'feature-not-available',
    path: '/clusters/:cluster/kafka/schemas',
    stub: async (page) => {
      await patched(page, CLUSTER_DETAIL, (detail) => {
        const features = detail.features as { entries: Json[] };
        return {
          ...detail,
          features: {
            ...features,
            entries: features.entries.map((entry) =>
              entry.id === 'kafka.schemas'
                ? { ...entry, state: 'UNAVAILABLE', reason: 'No schema registry is configured.', remedy: null }
                : entry,
            ),
          },
        };
      });
    },
  },
  { area: 'shell', id: 'plugin-unavailable-admin', path: '/p/sweep-no-such-plugin' },
  { area: 'shell', id: 'plugin-unavailable-reader', path: '/p/sweep-no-such-plugin', auth: 'reader' },
  // The signed-out screens.
  { area: 'shell', id: 'login-session-ended', path: '/login?reason=ended', auth: 'none', expectedStatus: [401] },
  {
    area: 'shell',
    id: 'login-refused',
    path: '/login',
    auth: 'none',
    expectedStatus: [401, 429],
    scenes: [
      { id: 'wrong-credentials', act: (page) => fill(page) },
      {
        id: 'throttled',
        act: async (page) => {
          await loginAnswer(page, 429, { title: 'Too many requests', status: 429 });
          await fill(page);
        },
      },
    ],
  },
  {
    area: 'shell',
    id: 'login-no-method',
    path: '/login',
    auth: 'none',
    expectedStatus: [401],
    stub: async (page) => {
      await providers(page, (route) => route.fulfill({ json: envelope([]) }));
    },
  },
  {
    area: 'shell',
    id: 'login-providers-failed',
    path: '/login',
    auth: 'none',
    expectedStatus: [401, 503],
    stub: async (page) => {
      await providers(page, (route) => route.fulfill(problem(503, 'unavailable', 'Unavailable')));
    },
  },
  {
    area: 'shell',
    id: 'login-second-factor',
    path: '/login',
    auth: 'none',
    expectedStatus: [401],
    stub: async (page) => {
      await loginAnswer(page, 200, SECOND_STEP);
    },
    scenes: [
      { id: 'totp', act: toSecondFactor },
      {
        id: 'recovery-code',
        act: async (page) => {
          await toSecondFactor(page);
          await page.getByRole('button', { name: 'Use a recovery code instead' }).click();
          await page.waitForTimeout(300);
        },
      },
      {
        id: 'refused-code',
        expectedStatus: [401],
        act: async (page) => {
          await toSecondFactor(page);
          await refuseCode(page, 401, 'second-factor-invalid');
          await page.getByLabel('Code from your authenticator app').fill('123456');
          await page.getByRole('button', { name: 'Verify' }).click();
          await page.waitForTimeout(700);
        },
      },
      {
        id: 'back-to-password',
        expectedStatus: [401],
        act: async (page) => {
          await toSecondFactor(page);
          await refuseCode(page, 401, 'sign-in-expired');
          await page.getByLabel('Code from your authenticator app').fill('123456');
          await page.getByRole('button', { name: 'Verify' }).click();
          await page.waitForTimeout(700);
        },
      },
    ],
  },
  // Changing the password: forced (the account was just created) and voluntary (from the user menu).
  {
    area: 'shell',
    id: 'change-password-forced',
    path: '/change-password',
    stub: async (page) => {
      await patched(
        page,
        (url) => url.pathname === '/api/v1/auth/me',
        (me) => ({ ...me, mustChangePassword: true }),
      );
    },
  },
  { area: 'shell', id: 'change-password-voluntary', path: '/change-password' },
  {
    area: 'shell',
    id: 'enrol-second-factor-required',
    path: '/enrol-second-factor',
    stub: async (page) => {
      await patched(
        page,
        (url) => url.pathname === '/api/v1/auth/me',
        (me) => ({
          ...me,
          secondFactorEnrolmentRequired: true,
        }),
      );
      await page.route('**/api/v1/auth/mfa/totp', (route) =>
        route.request().method() === 'POST'
          ? route.fulfill({
              json: {
                secret: 'JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP',
                otpauthUri: 'otpauth://totp/Rahdar:sweep?secret=JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP&issuer=Rahdar',
              },
            })
          : route.fallback(),
      );
    },
  },
];
