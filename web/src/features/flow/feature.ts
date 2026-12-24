import { IconAffiliate, IconChartSankey } from '@tabler/icons-react';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { clusterRoute, rootRoute } from '../../kernel/routing/roots.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { carriesWindow } from '../../kernel/time/window.ts';
import { validateDependencySearch } from './dependencies/search.ts';
import { validateFlowSearch } from './flowSearch.ts';
import {
  DestinationDependencies,
  DestinationInFlow,
  ClientConnections,
  ConnectionInFlow,
  RouteInFlow,
  FocusClient,
  SubscriptionDependencies,
  SubscriptionInFlow,
} from './rowActions.tsx';

const flowRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'flow',
  component: lazyFeatureView('flow', () => import('./FlowView.tsx'), 'FlowView'),
  validateSearch: validateFlowSearch,
  // Only the split pane has a history to show.
  search: { middlewares: [carriesWindow({ relative: true, when: (search) => search.tab === 'split' })] },
});

/** What stops when something goes, across every cluster the viewer may read. */
const dependenciesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'dependencies',
  validateSearch: validateDependencySearch,
  component: lazyFeatureView('flow', () => import('./dependencies/DependenciesPage.tsx'), 'DependenciesPage'),
});

/** Client connectivity and message flow: who sends where, how it routes, who consumes it. */
export const flowFeature = defineFeature({
  contract: CONTRACT,
  id: 'flow',
  routes: { cluster: [flowRoute], root: [dependenciesRoute] },
  estateNav: [{ group: 'messaging', order: 25, label: 'Dependencies', icon: IconAffiliate, path: 'dependencies' }],
  nav: [
    {
      group: 'observe',
      order: 15,
      label: 'Flow',
      icon: IconChartSankey,
      path: 'flow',
      keeps: ['tab', 'range', 'rank', 'limit', 'groupBy', 'layers', 'sort'],
      hotkey: 'f',
      permission: 'cluster:read',
    },
  ],
  slots: {
    'subscription.actions': [
      { id: 'flow.subscription', order: 40, section: 'open', Component: SubscriptionInFlow },
      { id: 'flow.subscription.dependencies', order: 45, section: 'open', Component: SubscriptionDependencies },
    ],
    'destination.actions': [
      { id: 'flow.destination', order: 40, section: 'open', Component: DestinationInFlow },
      { id: 'flow.destination.dependencies', order: 45, section: 'open', Component: DestinationDependencies },
    ],
    'connection.actions': [
      {
        id: 'flow.connection',
        feature: FEATURE.flowArtemisLinks,
        order: 40,
        section: 'open',
        Component: ConnectionInFlow,
      },
    ],
    'route.actions': [
      { id: 'flow.route', feature: FEATURE.flowArtemisLinks, order: 40, section: 'open', Component: RouteInFlow },
    ],
    'client.actions': [
      { id: 'flow.client.focus', order: 10, section: 'open', Component: FocusClient },
      {
        id: 'flow.client.connections',
        feature: FEATURE.flowArtemisLinks,
        order: 20,
        section: 'open',
        Component: ClientConnections,
      },
    ],
  },
  streamTopics: {
    flow: ({ clusterId, invalidate }) => invalidate(['clusters', clusterId, 'flow']),
  },
});
