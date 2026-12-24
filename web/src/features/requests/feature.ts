import { IconMessagePlus } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { rootRoute } from '../../kernel/routing/roots.ts';
import { validateRequestsSearch } from './search.ts';

const requestsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'requests',
  validateSearch: validateRequestsSearch,
  component: lazyFeatureView('requests', () => import('./RequestsPage.tsx'), 'RequestsPage'),
});

/** Asking for a topic or a queue one may not create, and answering those who ask. */
export const requestsFeature = defineFeature({
  contract: CONTRACT,
  id: 'requests',
  routes: { root: [requestsRoute] },
  estateNav: [
    { group: 'activity', order: 30, label: 'Requests', icon: IconMessagePlus, path: 'requests', keeps: ['closed'] },
  ],
});
