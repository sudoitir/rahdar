import { IconMoonStars } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { clusterRoute } from '../../kernel/routing/roots.ts';

const unusedRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'unused',
  component: lazyFeatureView('unused', () => import('./UnusedView.tsx'), 'UnusedView'),
});

/** The topics and queues nothing uses, with the evidence. */
export const unusedFeature = defineFeature({
  contract: CONTRACT,
  id: 'unused',
  routes: { cluster: [unusedRoute] },
  nav: [
    { group: 'messaging', order: 90, label: 'Unused', icon: IconMoonStars, path: 'unused', permission: 'cluster:read' },
  ],
});
