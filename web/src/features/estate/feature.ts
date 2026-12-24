import { createElement } from 'react';
import { IconBook2, IconHourglassLow, IconListDetails } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView, lazySlot } from '../../kernel/routing/lazy.tsx';
import { rootRoute } from '../../kernel/routing/roots.ts';
import { EstatePalette } from './EstatePalette.tsx';
import { OverviewSkeleton } from './OverviewSkeleton.tsx';
import { validateCatalogSearch, validateEstateSearch } from './search.ts';

/** The estate's Subscriptions page: every subscription of every cluster the viewer may read. */
const subscriptionsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'subscriptions',
  validateSearch: validateEstateSearch,
  component: lazyFeatureView('estate', () => import('./EstateSubscriptionsPage.tsx'), 'EstateSubscriptionsPage'),
});

/** What every topic, queue and group is for, and who owns it. */
const catalogRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'catalog',
  validateSearch: validateCatalogSearch,
  component: lazyFeatureView('estate', () => import('./CatalogPage.tsx'), 'CatalogPage'),
});

/** What is lost or runs out, in every cluster. */
const outlookRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'outlook',
  component: lazyFeatureView('estate', () => import('./OutlookPage.tsx'), 'OutlookPage'),
});

/** The estate level: what is true across every cluster the viewer may read. */
export const estateFeature = defineFeature({
  contract: CONTRACT,
  id: 'estate',
  routes: { root: [subscriptionsRoute, catalogRoute, outlookRoute] },
  palette: EstatePalette,
  slots: {
    'estate.dashboard': [
      {
        id: 'estate-overview',
        order: 10,
        Component: lazySlot(
          () => import('./EstateOverview.tsx'),
          'EstateOverview',
          '24rem',
          createElement(OverviewSkeleton),
        ),
      },
    ],
  },
  estateNav: [
    {
      group: 'messaging',
      order: 10,
      label: 'Subscriptions',
      icon: IconListDetails,
      path: 'subscriptions',
      keeps: ['q', 'cluster', 'sort'],
      hotkey: 's',
    },
    {
      group: 'messaging',
      order: 20,
      label: 'Catalog',
      icon: IconBook2,
      path: 'catalog',
      keeps: ['q', 'cluster', 'sort', 'type', 'tag', 'owner'],
    },
    {
      group: 'overview',
      order: 30,
      label: 'Outlook',
      icon: IconHourglassLow,
      path: 'outlook',
    },
  ],
});
