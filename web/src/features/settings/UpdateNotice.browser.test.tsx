import type { ReactNode } from 'react';
import { screen } from '@testing-library/react';
import { page, userEvent } from 'vitest/browser';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { UpdatesPanel } from './UpdatesPanel.tsx';
import { axeViolations, Frame, renderThemed, SCHEMES, type Scheme } from '../../test/browser.tsx';
import type { Release } from '../../kernel/updates/releases.ts';
import { UpdateChip } from '../../kernel/updates/UpdateChip.tsx';

const state = vi.hoisted(() => ({ value: {} as Record<string, unknown> }));

vi.mock('../../kernel/updates/useReleaseCheck.ts', () => ({ useReleaseCheck: () => state.value }));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, ...rest }: { children: ReactNode; to: string }) => (
    <a href={to} {...(rest as object)}>
      {children}
    </a>
  ),
}));

const day = 24 * 3_600_000;
const release = (version: string, breaking = false, age = 3): Release => ({
  version,
  publishedAt: new Date(Date.now() - age * day).toISOString(),
  url: `https://github.com/sudoitir/rahdar/releases/tag/${version}`,
  breaking,
});

/** The hook's answer for one state of the notice. */
function check(over: Record<string, unknown> = {}) {
  const newer = (over.newer as Release[] | undefined) ?? [
    release('2026.12.6', false, 1),
    release('2026.12.5', true, 4),
  ];
  return {
    enabled: true,
    disabledBecause: null,
    running: '2026.12.4',
    latest: newer[0] ?? release('2026.12.4', false, 5),
    newer,
    breakingCount: newer.filter((r) => r.breaking).length,
    checkedAt: Date.now() - 2 * 3_600_000,
    failure: null,
    isFetching: false,
    checkNow: async () => ({}),
    settingsTab: 'settings',
    skipped: false,
    skippedVersion: null,
    skip: () => undefined,
    unskip: () => undefined,
    failureHiddenUntil: null,
    hideFailure: () => undefined,
    showFailure: () => undefined,
    ...over,
  };
}

const STATES: Record<string, Record<string, unknown>> = {
  'newer-breaking': {},
  'newer-plain': { newer: [release('2026.12.5')] },
  'up-to-date': { newer: [], latest: release('2026.12.4', false, 5) },
  'turned-off': { enabled: false, disabledBecause: 'setting', newer: [], latest: null, checkedAt: null },
  permission: { enabled: false, disabledBecause: 'permission', newer: [], latest: null, checkedAt: null },
  nightly: {
    enabled: false,
    disabledBecause: 'build',
    running: null,
    newer: [],
    latest: null,
    checkedAt: null,
  },
  skipped: { skipped: true, skippedVersion: '2026.12.6' },
  failed: {
    newer: [],
    latest: null,
    checkedAt: null,
    failure: { failedAt: Date.now(), cause: 'rahdar.dev could not be reached from this browser' },
  },
  'failed-after-success': {
    failure: { failedAt: Date.now(), cause: 'rahdar.dev answered 503' },
    failureHiddenUntil: Date.now() + 7 * day,
  },
};

async function shot(name: string) {
  await page.screenshot({ path: `__screenshots__/update-${name}.png`, save: true });
}

beforeEach(() => {
  state.value = check();
});

describe('the update notice', () => {
  describe.each(SCHEMES)('in the %s scheme', (scheme: Scheme) => {
    it.each(['newer-breaking', 'newer-plain'])('chip and popover (%s) pass axe and stay in their box', async (name) => {
      state.value = check(STATES[name]);
      const { container } = renderThemed(
        <Frame width={480}>
          <div style={{ display: 'flex', justifyContent: 'flex-end', paddingBlock: 8 }}>
            <UpdateChip />
          </div>
        </Frame>,
        scheme,
      );
      const chip = screen.getByRole('button', { name: /is available/ });
      expect(chip.scrollWidth).toBeLessThanOrEqual(chip.clientWidth + 1);
      await shot(`chip-${name}-${scheme}`);
      await userEvent.click(chip);
      await screen.findByText(/is out/);
      await new Promise((r) => setTimeout(r, 250));
      expect(await axeViolations(document.body)).toEqual([]);
      await shot(`popover-${name}-${scheme}`);
      await userEvent.keyboard('{Escape}');
      await vi.waitFor(() => expect(document.activeElement).toBe(chip));
      expect(container).toBeTruthy();
    });

    it('the failed chip and popover pass axe and stay in their box', async () => {
      state.value = check(STATES.failed);
      renderThemed(
        <Frame width={480}>
          <div style={{ display: 'flex', justifyContent: 'flex-end', paddingBlock: 8 }}>
            <UpdateChip />
          </div>
        </Frame>,
        scheme,
      );
      const chip = screen.getByRole('button', { name: "Can't check for updates" });
      expect(chip.scrollWidth).toBeLessThanOrEqual(chip.clientWidth + 1);
      await shot(`chip-failed-${scheme}`);
      await userEvent.click(chip);
      await screen.findByText(/Nothing else is affected/);
      await new Promise((r) => setTimeout(r, 250));
      expect(await axeViolations(document.body)).toEqual([]);
      await shot(`popover-failed-${scheme}`);
      await userEvent.keyboard('{Escape}');
      await vi.waitFor(() => expect(document.activeElement).toBe(chip));
    });

    it.each(Object.keys(STATES))('Updates panel (%s) passes axe', async (name) => {
      state.value = check(STATES[name]);
      const { container } = renderThemed(
        <Frame width={960}>
          <UpdatesPanel />
        </Frame>,
        scheme,
      );
      await new Promise((r) => setTimeout(r, 100));
      expect(await axeViolations(container)).toEqual([]);
      expect(container.scrollWidth).toBeLessThanOrEqual(container.clientWidth + 1);
      await shot(`panel-${name}-${scheme}`);
    });
  });
});
