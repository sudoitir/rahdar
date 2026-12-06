import { createElement } from 'react';
import { IconListDetails } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView, lazySlot } from '../../kernel/routing/lazy.tsx';
import { rootRoute } from '../../kernel/routing/roots.ts';
import { EstatePalette } from './EstatePalette.tsx';
import { OverviewSkeleton } from './OverviewSkeleton.tsx';
import { validateEstateSearch } from './search.ts';

/** The estate's Subscriptions page: every subscription of every cluster the viewer may read. */
const subscriptionsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'subscriptions',
  validateSearch: validateEstateSearch,
  component: lazyFeatureView('estate', () => import('./EstateSubscriptionsPage.tsx'), 'EstateSubscriptionsPage'),
});

/** The estate level: what is true across every cluster the viewer may read. */
export const estateFeature = defineFeature({
  contract: CONTRACT,
  id: 'estate',
  routes: { root: [subscriptionsRoute] },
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
      hotkey: 's',
    },
  ],
});
