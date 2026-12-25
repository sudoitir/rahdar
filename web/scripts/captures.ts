import { createHash } from 'node:crypto';
import { mkdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { chromium, type Page } from '@playwright/test';
import react from '@vitejs/plugin-react';
import { createServer } from 'vite';

import { IMPORT_DELETES, NOW_ISO, type ScreenName } from '../src/test/captures/screens.ts';

/**
 * Photographs the screens of the real application, in light and dark, over the one dataset of
 * `src/test/captures/data.ts`, with no backend:
 *
 *   npm run captures -- <outDir> [screen | screen-state | states ...]
 *
 * Writes `<screen>-<scheme>.webp` as a 1440 by 900 window shows it and, when the screen holds more than that,
 * `<screen>-<scheme>-full.webp` with all of it. It fails on a request the dataset does not answer, on an uncaught error
 * and on a console error.
 *
 * The pictures are lossless. The README and the site show `dashboard`, its `-clusters` and `-trends`, `overview`, `board` and `outlook`, made smaller with
 * `cwebp -q 82 <outDir>/<name>.webp -o docs/img/readme/<name>.webp`.
 *
 * Besides the screens it photographs their states (`STATES`): a healthy estate, narrow windows, 200% zoom, a
 * paused page, and what the pointer and the keyboard bring up. A screen's name takes the screen, `<screen>-<state>` one
 * state, `states` all.
 */
const WINDOW = { width: 1440, height: 900 };

interface State {
  screens: readonly ScreenName[];
  /** The healthy estate. */
  quiet?: boolean;
  /** What the server says about approvals, and legal holds, by the names in `approvals.ts`, `plugins.ts`, `holds.ts`, `integrity.ts` and `destinations.ts` of `src/test/captures`. */
  case?: string;
  window?: { width: number; height: number };
  /** The window is this many times smaller and each pixel as many times larger, which is what zoom does. */
  zoom?: number;
  /** Shows all of the screen, however tall, instead of what the window holds. */
  whole?: boolean;
  /** Brings the state up, by role and name as a reader would. */
  act?: (page: Page) => Promise<unknown>;
}

const EVERY = [
  'dashboard',
  'board',
  'outlook',
  'overview',
  'subscriptions',
  'messages',
  'queue',
  'audit',
  'events',
  'dead-letters',
  'alert',
] as const;
const APPROVALS = [
  ...(['approvals', 'approvals-new', 'approvals-policy', 'approvals-edit', 'approvals-request'] as const),
  ...(['approvals-import', 'approval-notices'] as const),
] as const;
const HOLDS = ['holds', 'holds-released', 'holds-one', 'holds-new', 'holds-audit', 'holds-data'] as const;
const DESTINATIONS = [
  ...(['destinations', 'destinations-one', 'destinations-edit', 'destinations-syslog'] as const),
  ...(['destinations-webhook', 'destinations-splunk', 'destinations-elastic'] as const),
] as const;
const CONNECTORS = ['connectors', 'connectors-one'] as const;
const LISTS = ['subscriptions', 'messages', 'queue'] as const;
const editingSettings = async (page: Page) => {
  await page.getByRole('button', { name: 'Edit settings' }).click();
  await page.getByRole('dialog').getByLabel('Value of tasks.max').waitFor();
};
/** The command palette with this typed. */
const palette =
  (typed: string, waitFor: RegExp) =>
  async (page: Page): Promise<unknown> => {
    await page.keyboard.press('Control+k');
    await page.getByRole('textbox', { name: /Search views/ }).waitFor();
    if (typed) await page.keyboard.type(typed);
    return page.getByRole('button', { name: waitFor }).first().waitFor();
  };
const PEEKED = ['audit', 'events', 'dead-letters'] as const;
const rowNamed = (page: Page, n: number) => page.getByRole('grid').getByRole('row').nth(n);

/** A state of the approval screens: all of it, in the narrowest window they are made for. */
const approvals = (state: State): State => ({ window: { width: 1280, height: 800 }, whole: true, ...state });

/** A request for each kind of change and each way one ends, by its name in `requests.ts`, in both windows it is made for. */
const REQUEST_STATES = Object.fromEntries(
  [
    'purge',
    'setting',
    'role',
    'bulk',
    'policy',
    'near',
    'mine',
    'approved',
    'rejected',
    'expired',
    'failed',
    'partial',
  ].flatMap((name) => {
    const state: State = { screens: ['approvals-request'], case: name };
    return [
      [`r-${name}`, state],
      [`r-${name}-narrow`, { ...state, window: { width: 1280, height: 800 } }],
    ];
  }),
);

/** A file of policies chosen on the import page; what the server says of it is the `name` in `approvals.ts`. */
const importing = (name: string | undefined, more?: (page: Page) => Promise<unknown>, text?: string): State =>
  approvals({
    screens: ['approvals-import'],
    case: name,
    act: async (page) => {
      const policies = [{ id: IMPORT_DELETES, versions: [{ version: 3, deleted: true }] }];
      const content = text ?? JSON.stringify({ format: 'approval-policies', formatVersion: 1, policies });
      await page
        .locator('input[type=file]')
        .setInputFiles({ name: 'approval-policies.json', mimeType: 'application/json', buffer: Buffer.from(content) });
      await more?.(page);
    },
  });

/** Legal holds, in a state of `holds.ts`. */
const holds = (screens: readonly ScreenName[], name?: string, act?: State['act'], more?: State): State =>
  approvals({ screens, case: name, act, ...more });
const releasing = (page: Page) => page.getByRole('button', { name: 'Release…' }).click();
const ZOOMED = { window: { width: 640, height: 400 }, zoom: 2 };

/** The integrity of the audit trail, in a state of `integrity.ts`. */
const integrity = (name?: string, act?: State['act'], more?: State): State =>
  approvals({ screens: ['integrity'], case: name, act, ...more });
/** Service accounts, in a state of `serviceAccounts.ts`. */
const services = (name?: string, act?: State['act'], more?: State): State =>
  approvals({ screens: ['service-accounts'], case: name, act, ...more });
const itsKeys = (page: Page) => page.getByRole('button', { name: 'API keys of orders-deploy-pipeline' }).click();

const comparing = (page: Page) => page.getByRole('button', { name: 'Compare with a saved head…' }).click();
const turningOff = (page: Page) => page.getByRole('button', { name: 'Turn off…' }).click();

/** Opens the dialog that sends again, and chooses a day there, as far as `until`. */
const resending = (until: 'opened' | 'choosing' | 'chosen') => async (page: Page) => {
  await page.getByRole('button', { name: 'Send again from a date…' }).click();
  await page.getByRole('dialog').getByText('Choose a time to see how many entries that is.').waitFor();
  if (until === 'opened') return;
  await page.getByRole('button', { name: /^Written from/ }).click();
  await page.getByRole('button', { name: '15 December 2026' }).click();
  if (until === 'choosing') return;
  await page.getByRole('button', { name: 'Use this time' }).click();
  await page.getByText(/^5,312 entries\. The first|Choose an earlier time/).waitFor();
};

/** The tools that receive the audit trail, in a state of `destinations.ts`. */
const destinations = (screens: readonly ScreenName[], name?: string, act?: State['act'], more?: State): State =>
  approvals({ screens, case: name, act, ...more });
const pressing = (name: string | RegExp) => (page: Page) => page.getByRole('button', { name }).click();
const testing = async (page: Page) => {
  await pressing('Send a test')(page);
  await page.getByText(/^The test record/).waitFor();
};

/** What channels are told, in a state of `notices.ts`. */
const notices = (name?: string, act?: State['act']): State =>
  approvals({ screens: ['approval-notices'], case: name, act });

/** The dialog that stops the plugin deciding about approvals; `more` is done in it once it is open. */
const stopping = (
  verb: 'Disable' | 'Uninstall',
  name: string,
  { zoom, more }: { zoom?: number; more?: (page: Page) => Promise<unknown> } = {},
): State => ({
  screens: ['approval-plugin'],
  case: name,
  window: zoom ? { width: 640, height: 400 } : { width: 1280, height: 800 },
  zoom,
  act: async (page) => {
    await page.getByRole('tab', { name: 'Actions' }).click();
    await page.getByRole('button', { name: `${verb}…` }).click();
    await more?.(page);
  },
});

/** The actions of the plugin that hands its audit records over. */
const handingOver = (name: string, more?: (page: Page) => Promise<unknown>): State => ({
  screens: ['approval-plugin'],
  case: name,
  window: { width: 1280, height: 800 },
  act: async (page) => {
    await page.getByRole('tab', { name: 'Actions' }).click();
    await page.getByRole('heading', { name: 'Audit records' }).waitFor();
    await more?.(page);
  },
});

/** Scrolls until this heading stands under the header. */
const headed = (page: Page, name: string) =>
  page.getByRole('heading', { name, exact: true }).evaluate((el) => {
    el.style.scrollMarginTop = '4.5rem';
    el.scrollIntoView({ block: 'start' });
  });

const STATES: Record<string, State> = {
  /** The time control open over a list. */
  time: {
    screens: ['audit', 'events', 'dashboard'],
    act: async (page) => {
      await page
        .getByRole('group', { name: 'Time' })
        .getByRole('button', { name: /Any time|Last/ })
        .click();
      return page.getByRole('dialog').waitFor();
    },
  },
  quiet: { screens: ['dashboard', 'overview', 'subscriptions'], quiet: true },
  '1280': { screens: EVERY, window: { width: 1280, height: 800 } },
  // The 1280 by 800 window at 125% and at 150% zoom: the header shares what is left, and in the narrower one the
  // sidebar is its rail.
  '1024': { screens: ['dashboard', 'subscriptions'], window: { width: 1024, height: 640 } },
  '853': { screens: ['dashboard', 'subscriptions'], window: { width: 853, height: 533 } },
  zoom200: { screens: EVERY, zoom: 2 },
  // The same further down, where the lists are.
  lists200: {
    screens: ['dashboard', 'overview'],
    zoom: 2,
    act: (page) =>
      page
        .getByRole('heading', { name: /^(Clusters|Also waiting)$/ })
        .first()
        .evaluate((el) => el.scrollIntoView({ block: 'center' })),
  },
  foot200: {
    screens: ['dashboard'],
    zoom: 2,
    act: (page) =>
      page.getByRole('heading', { name: 'Also waiting' }).evaluate((el) => el.scrollIntoView({ block: 'center' })),
  },
  // The parts of the dashboard under its first screen, as the README shows them beside it.
  clusters: { screens: ['dashboard'], act: (page) => headed(page, 'Clusters') },
  // Nearer, or the end of the page would keep it from scrolling past the clusters.
  trends: { screens: ['dashboard'], zoom: 1.25, act: (page) => headed(page, 'Messages a second') },
  paused: {
    screens: LISTS,
    act: (page) => page.getByRole('button', { name: 'Pause auto-refresh' }).click(),
  },
  hover: { screens: LISTS, act: (page) => rowNamed(page, 7).hover() },
  // What one node holds, by subscription.
  load: { screens: ['overview'], act: (page) => page.getByRole('img', { name: /^artemis-b1: / }).hover() },
  focus: {
    screens: EVERY,
    act: async (page) => {
      const first = page.getByRole('main').getByRole('link').first();
      await first.focus();
      // The ring is for the keyboard: a key pressed once makes the browser draw it.
      await page.keyboard.press('Shift+Tab');
      await page.keyboard.press('Tab');
      for (let i = 0; i < 3; i += 1) await page.keyboard.press('Tab');
    },
  },
  row: { screens: LISTS, act: (page) => rowNamed(page, 8).getByRole('rowheader').click() },
  // The command palette: what can be done to the open row, and an action typed with a name.
  commands: {
    screens: ['subscriptions'],
    act: async (page) => {
      await rowNamed(page, 8).getByRole('rowheader').click();
      await palette('', /Pause/)(page);
    },
  },
  verb: { screens: ['subscriptions', 'overview'], act: palette('purge ledger', /Purge/) },
  keys: {
    screens: ['subscriptions'],
    act: async (page) => {
      await rowNamed(page, 8).getByRole('rowheader').click();
      await page.keyboard.press('Escape');
      await page.keyboard.press('Shift+Slash');
      await page.getByRole('dialog', { name: 'Keyboard shortcuts' }).waitFor();
    },
  },
  // A change that can be taken back, just after it was made.
  undo: {
    screens: ['subscriptions'],
    act: async (page) => {
      await rowNamed(page, 6).hover();
      await rowNamed(page, 6)
        .getByRole('button', { name: /^Actions for/ })
        .click();
      await page.getByRole('menuitem', { name: 'No consumers expected…' }).click();
      await page.getByRole('button', { name: 'Save', exact: true }).click();
      await page.getByRole('button', { name: 'Undo', exact: true }).waitFor();
    },
  },
  // A row read beside the list, reached with the keyboard: opened, then the next one.
  peek: {
    screens: PEEKED,
    act: async (page) => {
      await rowNamed(page, 1).getByRole('rowheader').click();
      await page.keyboard.press('ArrowDown');
      await page.keyboard.press('ArrowUp');
    },
  },
  peek1280: {
    screens: PEEKED,
    window: { width: 1280, height: 800 },
    act: (page) => rowNamed(page, 1).getByRole('rowheader').click(),
  },
  selected: {
    screens: LISTS,
    act: async (page) => {
      for (const n of [5, 6, 7]) {
        await rowNamed(page, n).hover();
        await rowNamed(page, n).getByRole('checkbox').click();
      }
    },
  },
  menu: {
    screens: LISTS,
    act: async (page) => {
      await rowNamed(page, 6).hover();
      await rowNamed(page, 6)
        .getByRole('button', { name: /^Actions for/ })
        .click();
    },
  },
  actions: {
    screens: ['messages', 'queue'],
    act: (page) => page.getByRole('button', { name: 'Actions', exact: true }).click(),
  },
  filter: {
    screens: ['messages'],
    act: (page) => page.getByRole('textbox', { name: 'Filter (SQL WHERE)' }).focus(),
  },
  sorted: {
    screens: ['subscriptions'],
    act: (page) => page.getByRole('grid').getByRole('button', { name: 'Name' }).click(),
  },
  dialog: {
    screens: ['subscriptions'],
    act: (page) => page.getByRole('button', { name: 'New subscription' }).click(),
  },
  // A connector with a password inside a setting: its page, its form, the review, and what was read sent as a new one.
  'k-narrow': approvals({ screens: ['connectors-one'] }),
  'k-edit': approvals({ screens: ['connectors-one'], act: editingSettings }),
  'k-untouched': approvals({
    screens: ['connectors-one'],
    act: async (page) => {
      await editingSettings(page);
      await page.getByRole('button', { name: 'Review change' }).click();
    },
  }),
  'k-review': approvals({
    screens: ['connectors-one'],
    act: async (page) => {
      await editingSettings(page);
      await page.getByLabel('Value of tasks.max').fill('4');
      await page
        .getByRole('textbox', { name: 'Value of connection.url' })
        .fill('jdbc:postgresql://other.example.com/a');
      await page.getByRole('button', { name: 'Review change' }).click();
      await page.getByRole('table', { name: 'Settings to change' }).waitFor();
    },
  }),
  'k-copy': approvals({
    screens: ['connectors'],
    act: async (page) => {
      await page.getByRole('button', { name: 'New connector' }).click();
      await page.getByRole('dialog').getByRole('textbox', { name: /name/i }).first().fill('orders-copy');
      await page.getByRole('combobox', { name: /class/i }).click();
      await page.getByRole('option').first().click();
      await page.getByRole('button', { name: 'Add a setting' }).click();
      await page.getByLabel('Setting', { exact: true }).fill('connection.url');
      await page
        .getByLabel('Value of connection.url')
        .fill('jdbc:postgresql://warehouse.example.com:5432/orders?user=loader&password=[redacted]&ssl=true');
      await page
        .getByRole('button', { name: 'Review change' })
        .or(page.getByRole('button', { name: /^Review/ }))
        .click();
    },
  }),
  // Certificates: the list, zoomed, and adding one.
  'c-narrow': approvals({ screens: ['certificates'] }),
  'c-zoomed': approvals({ screens: ['certificates'], ...ZOOMED }),
  'c-new': approvals({
    screens: ['certificates'],
    act: async (page) => {
      await page.getByRole('button', { name: 'Add certificate' }).click();
      await page.getByRole('dialog').getByRole('textbox', { name: 'Name' }).waitFor();
    },
  }),
  // Approvals: each state of the list, the form, a policy and a request.
  narrow: approvals({ screens: APPROVALS }),
  zoomed: approvals({ screens: APPROVALS, window: { width: 640, height: 400 }, zoom: 2 }),
  idle: approvals({ screens: ['approvals'], case: 'idle' }),
  'idle-wide': { screens: ['approvals'], case: 'idle', window: { width: 1920, height: 1080 } },
  empty: approvals({ screens: ['approvals', 'approvals-new', 'approval-notices'], case: 'empty' }),
  'empty-wide': { screens: ['approvals', 'approvals-new'], case: 'empty', window: { width: 1920, height: 1080 } },
  approver: approvals({ screens: ['approvals', 'approvals-new'], case: 'approver' }),
  release: approvals({ screens: ['approvals', 'approvals-new'], case: 'release' }),
  plugin: approvals({ screens: APPROVALS, case: 'plugin' }),
  ungated: approvals({ screens: ['approvals', 'approvals-policy', 'approvals-request'], case: 'ungated' }),
  bypassed: approvals({ screens: ['approvals', 'approvals-new'], case: 'bypassed' }),
  'bypassed-empty': approvals({ screens: ['approvals'], case: 'bypassed-empty' }),
  'by-cluster': approvals({ screens: ['approvals'], case: 'clusters' }),
  uncounted: approvals({ screens: ['approvals'], case: 'uncounted' }),
  placeless: approvals({ screens: ['approvals'], case: 'placeless' }),
  waiting: approvals({ screens: ['approvals', 'approvals-policy'], case: 'waiting' }),
  partial: approvals({ screens: ['approvals', 'approvals-policy'], case: 'partial' }),
  forbidden: approvals({
    screens: ['approvals', 'approvals-new', 'approvals-policy', 'approvals-import', 'approval-notices'],
    case: 'forbidden',
  }),
  loading: approvals({ screens: ['approvals', 'approvals-policy', 'approval-notices'], case: 'loading' }),
  error: approvals({
    screens: ['approvals', 'approvals-policy', 'approval-notices'],
    case: 'error',
    // A read that failed is asked again before the screen says so.
    act: (page) => page.getByRole('alert').waitFor(),
  }),
  deleted: approvals({ screens: ['approvals-policy'], case: 'deleted' }),
  nobody: approvals({ screens: ['approvals-request'], case: 'nobody' }),
  factor: approvals({ screens: ['approvals-request'], case: 'factor' }),
  ...REQUEST_STATES,
  chosen: approvals({
    screens: ['approvals-new'],
    act: async (page) => {
      await page.getByText('Single actions').click();
      await page.getByRole('combobox', { name: 'Actions' }).fill('purge');
    },
  }),
  invalid: approvals({
    screens: ['approvals-new'],
    act: async (page) => {
      await page.getByRole('checkbox', { name: 'Destructive changes' }).click();
      await page.getByRole('textbox', { name: 'Name' }).fill('Access changes');
      await page.getByRole('textbox', { name: 'Waits at most' }).fill('90');
      await page.getByRole('button', { name: 'Create policy' }).click();
    },
  }),
  changed: approvals({
    screens: ['approvals-edit'],
    act: (page) => page.getByRole('switch', { name: /second factor/ }).click(),
  }),
  remove: approvals({
    screens: ['approvals-policy'],
    act: (page) => page.getByRole('button', { name: 'Delete…' }).click(),
  }),
  last: approvals({
    screens: ['approvals-policy'],
    case: 'last',
    act: (page) => page.getByRole('button', { name: 'Delete…' }).click(),
  }),
  // What waits to take over from a plugin, and forgetting it.
  withdraw: approvals({
    screens: ['approvals'],
    case: 'plugin',
    act: (page) => page.getByRole('button', { name: 'Withdraw…' }).click(),
  }),
  // A file of policies: what it would do, and what keeps it from being imported.
  file: importing(undefined),
  'file-unticked': importing(undefined, (page) =>
    page.getByRole('button', { name: /^Import \d/ }).click({ delay: 2500 }),
  ),
  'file-plugin': importing('plugin'),
  'file-manager': importing('manager'),
  'file-same': importing('same'),
  'file-wrong': importing(undefined, undefined, '<policies/>'),
  // What each notification channel is told about requests.
  none: notices('none'),
  limited: notices('limited'),
  unheard: notices('unheard'),
  stopped: notices('stopped'),
  reader: notices('reader'),
  change: notices('plugin', (page) =>
    page.getByRole('button', { name: 'Change what platform-operations is told' }).click(),
  ),
  choose: notices(undefined, (page) => page.getByRole('button', { name: 'Choose what team-leads is told' }).click()),
  stop: notices(undefined, async (page) => {
    await page.getByRole('button', { name: 'Change what on-call is told' }).click();
    await page.getByRole('button', { name: 'Stop telling it…' }).click();
  }),
  // Stopping a plugin that decides about approvals: each thing its dialog can have to say.
  takeover: stopping('Disable', 'takeover'),
  'takeover-uninstall': stopping('Uninstall', 'takeover'),
  nothing: stopping('Disable', 'nothing'),
  'nothing-uninstall': stopping('Uninstall', 'nothing'),
  unticked: stopping('Disable', 'nothing', {
    more: (page) => page.getByRole('button', { name: 'Disable Acme Gate' }).click(),
  }),
  partly: stopping('Disable', 'partly'),
  obstacles: stopping('Disable', 'obstacles'),
  'obstacles-uninstall': stopping('Uninstall', 'obstacles'),
  reading: stopping('Disable', 'reading'),
  signin: stopping('Uninstall', 'signin'),
  many: stopping('Uninstall', 'many'),
  'many-all': stopping('Uninstall', 'many', {
    more: (page) => page.getByRole('button', { name: /^Show all/ }).click(),
  }),
  many200: stopping('Uninstall', 'many', { zoom: 2 }),
  // A plugin that keeps the audit trail: its hand-over, and what stopping it leads to.
  'audit-start': handingOver('audit-start'),
  'audit-behind': handingOver('audit-behind'),
  'audit-done': handingOver('audit-done'),
  'audit-give-up': handingOver('audit-behind', (page) => page.getByRole('button', { name: 'Give up…' }).click()),
  'audit-switch': stopping('Disable', 'audit-switch'),
  'audit-switch200': stopping('Disable', 'audit-switch', { zoom: 2 }),
  'audit-switch-behind': stopping('Disable', 'audit-behind'),
  'audit-holds': stopping('Uninstall', 'audit-holds'),
  // The pages below Administration in a wide window, where a page that ends early shows.
  wide: {
    screens: [...APPROVALS, ...HOLDS, ...DESTINATIONS, 'integrity'],
    window: { width: 1920, height: 1080 },
  },
  // Legal holds: the list, one hold, placing and releasing.
  'h-narrow': holds(HOLDS),
  'h-zoomed': holds(HOLDS, undefined, undefined, { screens: HOLDS, ...ZOOMED }),
  'h-empty': holds(['holds'], 'empty'),
  'h-upgrade': holds(['holds'], 'upgrade'),
  'h-full': holds(['holds'], 'full'),
  'h-forever': holds(['holds', 'holds-one'], 'forever'),
  'h-failed': holds(['holds'], 'failed'),
  'h-forbidden': holds(HOLDS, 'forbidden'),
  'h-loading': holds(['holds', 'holds-one'], 'loading'),
  'h-error': holds(['holds', 'holds-one', 'holds-new'], 'error', (page) => page.getByRole('alert').first().waitFor()),
  'h-partial': holds(['holds', 'holds-one'], 'partial', (page) =>
    page.getByText('Waiting releases could not be read').waitFor(),
  ),
  'h-waiting': holds(['holds', 'holds-one'], 'waiting'),
  'h-ended': holds(['holds-one'], 'released'),
  'h-mixed': holds(['holds-one'], 'mixed'),
  'h-refused': holds(['holds-one'], 'refused'),
  'h-nobody': holds(['holds-new'], 'nobody'),
  'h-invalid': holds(['holds-new'], undefined, (page) => page.getByRole('button', { name: 'Place hold' }).click()),
  'h-unknown': holds(['holds-one', 'holds-new'], 'unknown', (page) =>
    page
      .getByText(/not known/)
      .first()
      .waitFor(),
  ),
  'h-reader': holds(['holds-data'], 'reader', async (page) => {
    await page.getByRole('grid').getByText('Audit trail').click();
    await page.getByRole('button', { name: 'Preview' }).click();
    await page.getByText(/kept longer/).waitFor();
  }),
  'h-release-unknown': holds(['holds-one'], 'unknown', releasing),
  'h-release': holds(['holds-one'], undefined, releasing),
  'h-release-mixed': holds(['holds-one'], 'mixed', releasing),
  'h-release-forever': holds(['holds-one'], 'forever', releasing),
  'h-release-refused': holds(['holds-one'], 'refused', releasing),
  'h-release-held': holds(['holds-one'], 'held', async (page) => {
    await releasing(page);
    await page.getByRole('textbox', { name: 'Why it is released' }).fill('The case is closed.');
  }),
  'h-release-zoomed': holds(['holds-one'], undefined, releasing, { screens: ['holds-one'], ...ZOOMED }),
  'h-event': holds(['holds-audit'], undefined, (page) =>
    page.getByRole('grid').getByRole('row').nth(3).getByRole('rowheader').click(),
  ),
  // Service accounts: the list, the keys of one, and creating one.
  's-narrow': services(),
  's-zoomed': services(undefined, undefined, { screens: ['service-accounts'], ...ZOOMED }),
  's-empty': services('empty'),
  's-loading': services('loading'),
  's-error': services('error', (page) => page.getByRole('alert').first().waitFor()),
  's-keys': services(undefined, async (page) => {
    await itsKeys(page);
    await page.getByText('github-actions').first().waitFor();
  }),
  's-new': services(undefined, async (page) => {
    await page.getByRole('button', { name: 'New service account' }).click();
    await page.getByRole('dialog').getByRole('textbox', { name: 'Name' }).waitFor();
  }),
  // The integrity of the audit trail: the chain, what a check said, and the ways on.
  'i-narrow': integrity(),
  'i-zoomed': integrity(undefined, undefined, { screens: ['integrity'], ...ZOOMED }),
  ...Object.fromEntries(
    [
      ...['never', 'started', 'unchecked', 'first', 'verified', 'compared', 'incomplete', 'broken', 'cut', 'rewritten'],
      ...['earlier', 'running', 'comparing', 'unfinished', 'off', 'behind', 'failing', 'waiting', 'forever'],
      ...['auditor', 'forbidden', 'loading', 'kept'],
    ].map((name) => [`i-${name}`, integrity(name)]),
  ),
  'i-error': integrity('error', (page) => page.getByRole('alert').first().waitFor()),
  'i-broken-zoomed': integrity('broken', undefined, { screens: ['integrity'], ...ZOOMED }),
  'i-compare': integrity(undefined, comparing),
  'i-compare-wrong': integrity(undefined, async (page) => {
    await comparing(page);
    await page.getByRole('textbox', { name: 'Saved heads' }).fill('48211 9f3c1b7e52d8');
    await page.getByRole('button', { name: 'Check and compare' }).click();
  }),
  'i-turn-off': integrity(undefined, turningOff),
  'i-turn-off-held': integrity('held', turningOff),
  // The tools that receive the audit trail: the list, one of them in every state, and the form of each kind.
  'd-narrow': destinations(DESTINATIONS),
  'd-zoomed': destinations(DESTINATIONS, undefined, undefined, { screens: DESTINATIONS, ...ZOOMED }),
  'd-mixed': destinations(['destinations'], 'mixed'),
  'd-mixed-zoomed': destinations(['destinations'], 'mixed', undefined, { screens: ['destinations'], ...ZOOMED }),
  'd-none': destinations(['destinations', 'destinations-splunk'], 'none'),
  'd-one': destinations(['destinations'], 'one'),
  'd-full': destinations(['destinations'], 'full'),
  'd-waiting': destinations(['destinations', 'destinations-one'], 'waiting'),
  'd-forbidden': destinations(['destinations', 'destinations-one', 'destinations-syslog'], 'forbidden'),
  'd-loading': destinations(['destinations', 'destinations-one'], 'loading'),
  'd-error': destinations(['destinations'], 'error', (page) => page.getByRole('alert').first().waitFor()),
  'd-gone': destinations(['destinations-one'], 'gone'),
  ...Object.fromEntries(
    ['failing', 'nearly-lost', 'busy', 'refused', 'paused', 'late', 'new', 'syslog', 'webhook'].map((name) => [
      `d-${name}`,
      destinations(['destinations-one'], name),
    ]),
  ),
  'd-refused-zoomed': destinations(['destinations-one'], 'refused', undefined, {
    screens: ['destinations-one'],
    ...ZOOMED,
  }),
  'd-edit-webhook': destinations(['destinations-edit'], 'webhook'),
  'd-edit-moved': destinations(['destinations-edit'], 'webhook', async (page) => {
    await page.getByRole('textbox', { name: 'Address' }).fill('https://other.example.com');
    await pressing('Save')(page);
  }),
  'd-edit-path': destinations(['destinations-edit'], 'webhook', async (page) => {
    await page.getByRole('textbox', { name: 'Address' }).fill('https://hooks.example.com/audit');
    await pressing('Save')(page);
  }),
  'd-private-key': destinations(['destinations-edit'], 'webhook', async (page) => {
    await page
      .getByRole('textbox', { name: 'Certificate of a private authority' })
      .fill('-----BEGIN PRIVATE KEY-----\nExample\n-----END PRIVATE KEY-----');
    await pressing('Save')(page);
  }),
  'd-tested-stale': destinations(['destinations-one'], 'test-stale', async (page) => {
    await pressing('Send a test')(page);
    await page.getByText('No test record was sent').waitFor();
  }),
  'd-tested': destinations(['destinations-one'], undefined, testing),
  'd-tested-syslog': destinations(['destinations-one'], 'syslog', testing),
  'd-tested-failed': destinations(['destinations-one'], 'test-failed', testing),
  'd-invalid': destinations(
    ['destinations-syslog', 'destinations-webhook', 'destinations-elastic'],
    'none',
    pressing('Add and send a test'),
  ),
  'd-older': destinations(['destinations-splunk'], 'older', async (page) => {
    await page.getByRole('textbox', { name: 'Name' }).fill('splunk-security');
    await page.getByRole('textbox', { name: 'Address' }).fill('https://splunk.example.com:8088');
    await page.getByLabel('Token', { exact: true }).fill('0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0');
    await pressing('Add and send a test')(page);
    await page.getByText('The upgrade is not finished').waitFor();
  }),
  'd-resend': destinations(['destinations-one'], undefined, resending('opened')),
  'd-resend-choosing': destinations(['destinations-one'], undefined, resending('choosing')),
  'd-resend-counted': destinations(['destinations-one'], undefined, resending('chosen')),
  'd-resend-incomplete': destinations(['destinations-one'], 'resend-incomplete', resending('chosen')),
  'd-resend-nothing': destinations(['destinations-one'], 'resend-nothing', resending('chosen')),
  'd-resend-paused': destinations(['destinations-one'], 'paused', resending('chosen')),
  'd-resend-held': destinations(['destinations-one'], 'held', resending('chosen')),
  'd-resend-zoomed': destinations(['destinations-one'], undefined, resending('chosen'), {
    screens: ['destinations-one'],
    ...ZOOMED,
  }),
  'd-not-current': destinations(['destinations-one'], 'not-current', async (page) => {
    await page.getByRole('button', { name: 'Send a test' }).click();
    await page.getByText('Not current').waitFor();
  }),
  'd-pause': destinations(['destinations-one'], undefined, pressing('Pause…')),
  'd-delete': destinations(['destinations-one'], 'failing', pressing('Delete…')),
  'd-leave-out': destinations(['destinations-one'], 'refused', pressing(/^Leave entry/)),
  'd-leave-out-held': destinations(['destinations-one'], 'held', pressing(/^Leave entry/)),
};

/** Every picture there is, by the name of its file. */
const SHOTS = new Map<string, { screen: ScreenName; state?: State }>([
  ...[...EVERY, ...APPROVALS, ...HOLDS, 'integrity' as const, ...DESTINATIONS, ...CONNECTORS].map(
    (screen) => [screen, { screen }] as const,
  ),
  ...Object.entries(STATES).flatMap(([name, state]) =>
    state.screens.map((screen) => [`${screen}-${name}`, { screen, state }] as const),
  ),
]);
const TALLEST = 8_000;

const [outDir, ...only] = process.argv.slice(2);
const chosen =
  only.length === 0
    ? [...SHOTS.keys()]
    : only.flatMap((name) =>
        name === 'states'
          ? [...SHOTS.keys()].slice(
              EVERY.length + APPROVALS.length + HOLDS.length + 1 + DESTINATIONS.length + CONNECTORS.length,
            )
          : name,
      );
const unknown = chosen.filter((name) => !SHOTS.has(name));
if (!outDir || unknown.length > 0) {
  console.error(`Usage: npm run captures -- <outDir> [states | ${[...SHOTS.keys()].join(' | ')}]`);
  process.exit(2);
}
const out = resolve(outDir);
mkdirSync(out, { recursive: true });

const root = resolve(import.meta.dirname, '..');
const server = await createServer({
  root,
  configFile: false,
  logLevel: 'warn',
  plugins: [react()],
  // One per checkout: copies of this worktree may share node_modules.
  cacheDir: resolve(root, 'node_modules/.vite-captures', createHash('sha1').update(root).digest('hex').slice(0, 8)),
  optimizeDeps: {
    entries: ['src/test/captures/index.html'],
    exclude: ['elkjs/lib/elk-worker.min.js?url'],
  },
  server: { host: '127.0.0.1', port: 0, hmr: false, watch: null },
});

/** Waits until nothing is asked for, every declared font is loaded and the layout has held still for half a second. */
async function settle(page: Page): Promise<void> {
  let last = '';
  let still = 0;
  for (let i = 0; i < 200 && still < 5; i += 1) {
    await page.evaluate('harness.loadFonts()');
    await page.waitForTimeout(100);
    const now = await page.evaluate<string>('harness.picture()');
    still = now !== '' && now === last ? still + 1 : 0;
    last = now;
  }
  if (still < 5) throw new Error('The screen did not settle within 20 s');
}

/** How many pixels of the screen are out of sight. */
const hidden = (page: Page) => page.evaluate<number>('harness.hidden()');

/** Makes the window as tall as what it shows; whether it had to. */
async function grow(page: Page, window: { width: number; height: number }): Promise<boolean> {
  let { height } = window;
  for (let more = await hidden(page); more > 1 && height < TALLEST; more = await hidden(page)) {
    height = Math.min(TALLEST, height + more);
    await page.setViewportSize({ width: window.width, height });
    await settle(page);
  }
  return height > window.height;
}

const problems: string[] = [];
await server.listen();
const base = server.resolvedUrls?.local[0];
if (!base) throw new Error('The dev server gave no address');
const browser = await chromium.launch();
try {
  for (const name of chosen) {
    const { screen, state = undefined } = SHOTS.get(name)!;
    const zoom = state?.zoom ?? 1;
    const window = state?.window ?? { width: WINDOW.width / zoom, height: WINDOW.height / zoom };
    for (const scheme of ['light', 'dark'] as const) {
      const file = `${name}-${scheme}`;
      const context = await browser.newContext({
        viewport: window,
        deviceScaleFactor: 2 * zoom,
        colorScheme: scheme,
        reducedMotion: 'reduce',
        locale: 'en-GB',
        timezoneId: 'UTC',
      });
      const page = await context.newPage();
      // Node asks the dev server, not Chromium: containers starting on this machine change its network interfaces, and
      // Chromium then aborts whatever it is loading (net::ERR_NETWORK_CHANGED).
      await page.route('**/*', async (route) => {
        const res = await fetch(route.request().url());
        await route.fulfill({
          status: res.status,
          contentType: res.headers.get('content-type') ?? undefined,
          body: Buffer.from(await res.arrayBuffer()),
        });
      });
      // Only `Date` stands still: timers and frames run, so the application does too.
      await page.routeWebSocket('**/*', () => {});
      await page.clock.setFixedTime(new Date(NOW_ISO));
      page.on('pageerror', (error) => problems.push(`${file}: ${error.message}`));
      page.on('console', (message) => {
        if (message.type() === 'error') problems.push(`${file}: ${message.text()}`);
      });
      const query = new URLSearchParams({ screen, scheme });
      if (state?.quiet) query.set('quiet', '');
      if (state?.case) query.set('case', state.case);
      await page.goto(`${base}src/test/captures/index.html?${query}`);
      await page.waitForFunction('window.harness && document.body.innerText.trim()', undefined, { timeout: 180_000 });
      await settle(page);
      if (state?.act) {
        await state.act(page);
        await settle(page);
      }
      if (state?.whole) await grow(page, window);
      await page.screenshot({ path: resolve(out, `${file}.webp`), animations: 'disabled', caret: 'hide' });
      console.log(`wrote ${file}.webp`);

      // Any other state is a window as somebody sees it; only the screens themselves are also photographed whole.
      if (state) {
        await context.close();
        continue;
      }
      if (await grow(page, window)) {
        await page.screenshot({ path: resolve(out, `${file}-full.webp`), animations: 'disabled', caret: 'hide' });
        console.log(`wrote ${file}-full.webp`);
      }
      await context.close();
    }
  }
} catch (error) {
  problems.push(String(error));
} finally {
  await browser.close();
  await server.close();
}

if (problems.length > 0) {
  console.error(`${problems.length} problems:\n${[...new Set(problems)].join('\n')}`);
  process.exit(1);
}
