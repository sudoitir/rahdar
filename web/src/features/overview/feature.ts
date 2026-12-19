import { IconLayoutDashboard } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { clusterRoute } from '../../kernel/routing/roots.ts';

/** A cluster's own address is its Overview: every system has one, so no feature of the cluster gates it. */
const overviewRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: '/',
  component: lazyFeatureView('overview', () => import('./ClusterOverview.tsx'), 'ClusterOverview'),
});

/** What a cluster is doing now: its health, what needs the operator, its figures, recent activity and its nodes. */
export const overviewFeature = defineFeature({
  contract: CONTRACT,
  id: 'overview',
  routes: { cluster: [overviewRoute] },
  nav: [
    {
      group: 'observe',
      order: 1,
      label: 'Overview',
      icon: IconLayoutDashboard,
      // The cluster's own address, with nothing after it.
      path: '',
      hotkey: 'g',
      permission: 'cluster:read',
    },
  ],
});
