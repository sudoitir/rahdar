import { IconSettings } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { rootRoute } from '../../kernel/routing/roots.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { DisplaySection, EncryptionKeysPanel, RahdarHealthPanel } from './sections.tsx';
import { settingsSearch } from './SettingsPage.tsx';
import { UpdatesPanel } from './UpdatesPanel.tsx';

const settingsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'settings',
  component: lazyFeatureView('settings', () => import('./SettingsPage.tsx'), 'SettingsPage'),
  // The open tab is a category's or an `estate.settings.sections` contribution's id; the page falls back to the
  // first tab for any other. `q` is the search and `modified` the "Modified only" filter.
  validateSearch: settingsSearch,
});

/**
 * The estate's Settings page, behind `settings:read`: Rahdar's settings by category, which apply to the whole
 * installation (ADR-0235). What is not installation configuration lives elsewhere: a cluster's own settings on its
 * Settings page, display preferences on the account page, encryption keys and Rahdar's health under Administration.
 */
export const settingsFeature = defineFeature({
  contract: CONTRACT,
  id: 'settings',
  routes: { root: [settingsRoute] },
  estateNav: [
    {
      group: 'administration',
      order: 20,
      label: 'Settings',
      icon: IconSettings,
      path: 'settings',
      access: [{ permission: 'settings:read' }],
    },
  ],
  slots: {
    // Yours alone and ungated, so it sits with the rest of what is yours.
    'account.sections': [{ id: 'settings-display', order: 40, title: 'Display', Component: DisplaySection }],
    'admin.tabs': [
      {
        id: 'encryption-keys',
        order: 55,
        title: 'Encryption keys',
        group: 'installation',
        Component: EncryptionKeysPanel,
      },
      { id: 'rahdar-health', order: 80, title: 'Rahdar health', group: 'support', Component: RahdarHealthPanel },
      { id: 'updates', order: 85, title: 'Updates', group: 'support', Component: UpdatesPanel },
    ],
  },
});
