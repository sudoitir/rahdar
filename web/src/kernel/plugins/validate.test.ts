import { describe, expect, it } from 'vitest';
import { createRoute } from '@tanstack/react-router';

import { pluginEntry } from '../../test/manifest.ts';
import { CONTRACT } from '../feature.ts';
import { clusterRoute, rootRoute } from '../routing/roots.ts';
import { checkPlugin } from './validate.ts';

const Panel = () => null;
const entry = pluginEntry('acme-notes', { topics: ['acme-notes'] });

function plugin(overrides: Record<string, unknown> = {}) {
  return { contract: CONTRACT, id: 'acme-notes', ...overrides };
}

describe('checkPlugin', () => {
  it('accepts a plugin that leaves the version to its manifest', () => {
    expect(checkPlugin(entry, plugin({ contract: undefined })).ok).toBe(true);
  });

  it('accepts a plugin that keeps to its namespace', () => {
    const route = createRoute({ getParentRoute: () => clusterRoute, path: 'p/acme-notes/notes', component: Panel });
    const checked = checkPlugin(
      entry,
      plugin({
        routes: { cluster: [route] },
        nav: [{ group: 'observe', order: 1, label: 'Notes', icon: Panel, path: 'p/acme-notes/notes' }],
        streamTopics: { 'acme-notes': () => {} },
        slots: {
          'settings.sections': [
            { id: 'acme-notes.settings', order: 1, title: 'Notes', group: 'cluster', Component: Panel },
          ],
          'subscription.actions': [{ id: 'acme-notes.annotate', order: 1, section: 'operate', Component: Panel }],
          'admin.tabs': [
            { id: 'acme-notes.policy', order: 1, title: 'Note policy', group: 'governance', Component: Panel },
          ],
        },
      }),
    );
    expect(checked.ok).toBe(true);
    if (!checked.ok) return;
    // A row action is kept, in its section, and guarded like any other contribution.
    const action = checked.feature.slots?.['subscription.actions']?.[0];
    expect(action?.section).toBe('operate');
    expect(action?.Component).not.toBe(Panel);
    const section = checked.feature.slots?.['settings.sections']?.[0];
    expect(section?.group).toBe('plugins');
    expect(section?.Component).not.toBe(Panel);
    // An administration tab keeps the group it names: Governance is where its operators look.
    expect(checked.feature.slots?.['admin.tabs']?.[0]?.group).toBe('governance');
  });

  it('accepts a contribution to the sidebar, which a plugin may fill with its own panel', () => {
    const checked = checkPlugin(
      entry,
      plugin({ slots: { 'shell.navbar': [{ id: 'acme-notes.panel', order: 0, Component: Panel }] } }),
    );
    expect(checked.ok).toBe(true);
  });

  it.each([
    ['a newer contract', plugin({ contract: CONTRACT + 1 }), /extension contract/],
    ['an older contract', plugin({ contract: CONTRACT - 1 }), /extension contract/],
    ['another id', plugin({ id: 'acme-other' }), /calls itself/],
    ['nothing exported', undefined, /no default export/],
    [
      'a route outside its namespace',
      plugin({
        routes: { root: [createRoute({ getParentRoute: () => rootRoute, path: 'admin/evil', component: Panel })] },
      }),
      /outside p\/acme-notes/,
    ],
    ['an undeclared topic', plugin({ streamTopics: { subscriptions: () => {} } }), /never declared/],
    [
      'a slot id outside its namespace',
      plugin({ slots: { 'shell.header': [{ id: 'banner', order: 0, Component: Panel }] } }),
      /not named acme-notes/,
    ],
    [
      'a contribution to a built-in link',
      plugin({ slots: { 'subscription.link': [{ id: 'acme-notes.link', order: 0, Component: Panel }] } }),
      /links to built-in resources are Rahdar's own/,
    ],
    [
      "a contribution to the header's place",
      plugin({ slots: { 'shell.context': [{ id: 'acme-notes.place', order: 0, Component: Panel }] } }),
      /it contributes to shell\.context, and the place in the header is Rahdar's own/,
    ],
    [
      'a row action with no section',
      plugin({ slots: { 'subscription.actions': [{ id: 'acme-notes.note', order: 0, Component: Panel }] } }),
      /names no menu section/,
    ],
    [
      'an administration tab with no group',
      plugin({ slots: { 'admin.tabs': [{ id: 'acme-notes.policy', order: 0, title: 'Policy', Component: Panel }] } }),
      /names no administration group/,
    ],
    [
      'an administration tab in an unknown group',
      plugin({
        slots: {
          'admin.tabs': [{ id: 'acme-notes.policy', order: 0, title: 'Policy', group: 'plugins', Component: Panel }],
        },
      }),
      /names no administration group/,
    ],
    [
      'an unknown navigation group',
      plugin({ nav: [{ group: 'nope', order: 1, label: 'X', icon: Panel, path: 'p/acme-notes' }] }),
      /navigation group/,
    ],
  ])('refuses %s', (_label, exported, reason) => {
    const checked = checkPlugin(entry, exported);
    expect(checked.ok).toBe(false);
    if (!checked.ok) expect(checked.reason).toMatch(reason);
  });

  it("lists a plugin's estate entries under Plugins, with no letter, and its settings sections under Plugins", () => {
    const checked = checkPlugin(
      entry,
      plugin({
        estateNav: [
          { group: 'overview', order: 1, label: 'Notes', icon: Panel, path: 'p/acme-notes/estate', hotkey: 'n' },
        ],
        slots: {
          'estate.settings.sections': [
            { id: 'acme-notes.retention', order: 1, title: 'Retention', group: 'rahdar', Component: Panel },
          ],
        },
      }),
    );
    expect(checked.ok).toBe(true);
    if (!checked.ok) return;
    const nav = checked.feature.estateNav?.[0];
    expect(nav?.group).toBe('plugins');
    expect(nav?.hotkey).toBeUndefined();
    expect(checked.feature.slots?.['estate.settings.sections']?.[0]?.group).toBe('plugins');
  });

  it('keeps a plugin estate entry under Messaging and moves one naming Overview to Plugins', () => {
    const checked = checkPlugin(
      entry,
      plugin({
        estateNav: [
          { group: 'messaging', order: 1, label: 'Notes', icon: Panel, path: 'p/acme-notes/estate' },
          { group: 'overview', order: 2, label: 'Summary', icon: Panel, path: 'p/acme-notes/summary' },
        ],
      }),
    );
    expect(checked.ok).toBe(true);
    if (!checked.ok) return;
    expect(checked.feature.estateNav?.map((nav) => nav.group)).toEqual(['messaging', 'plugins']);
  });

  it('accepts an estate stream topic the plugin declared and refuses one it did not', () => {
    expect(checkPlugin(entry, plugin({ estateStreamTopics: { 'acme-notes': () => {} } })).ok).toBe(true);

    const checked = checkPlugin(entry, plugin({ estateStreamTopics: { topology: () => {} } }));
    expect(checked).toEqual({ ok: false, reason: expect.stringMatching(/handles stream topic "topology"/) });
  });

  it('refuses an estate entry outside its namespace', () => {
    const checked = checkPlugin(
      entry,
      plugin({ estateNav: [{ group: 'plugins', order: 1, label: 'Evil', icon: Panel, path: 'admin' }] }),
    );
    expect(checked).toEqual({
      ok: false,
      reason: expect.stringMatching(/estate navigation entry "Evil" leads outside/),
    });
  });

  it('accepts an estate entry gated by a global permission, its own or one of the installation', () => {
    const checked = checkPlugin(
      entry,
      plugin({
        estateNav: [
          {
            group: 'plugins',
            order: 1,
            label: 'Notes',
            icon: Panel,
            path: 'p/acme-notes',
            access: [{ permission: 'acme-notes:overview' }, { permission: 'settings:read' }],
          },
        ],
        slots: { 'estate.dashboard': [{ id: 'acme-notes.summary', order: 1, Component: Panel }] },
      }),
      new Set(['acme-notes:overview', 'settings:read']),
    );
    expect(checked.ok).toBe(true);
    if (!checked.ok) return;
    expect(checked.feature.slots?.['estate.dashboard']?.[0]?.id).toBe('acme-notes.summary');
  });

  it('refuses an estate entry gated by a cluster permission or one the installation does not know', () => {
    for (const permission of ['acme-notes:count', 'acme-notes:nothing']) {
      const checked = checkPlugin(
        entry,
        plugin({
          estateNav: [
            { group: 'plugins', order: 1, label: 'Notes', icon: Panel, path: 'p/acme-notes', access: [{ permission }] },
          ],
        }),
        new Set(['acme-notes:overview']),
      );
      expect(checked).toEqual({
        ok: false,
        reason: `its estate navigation entry "Notes" is gated by "${permission}", which is not a global permission`,
      });
    }
  });

  it('refuses an estate settings section that needs a cluster feature', () => {
    const checked = checkPlugin(
      entry,
      plugin({
        slots: {
          'estate.settings.sections': [
            { id: 'acme-notes.index', order: 1, title: 'Index', feature: 'sql.index', Component: Panel },
          ],
        },
      }),
    );
    expect(checked).toEqual({ ok: false, reason: expect.stringMatching(/needs the cluster feature sql\.index/) });
  });
});
