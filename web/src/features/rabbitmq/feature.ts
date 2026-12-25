import { IconAdjustmentsHorizontal, IconArrowsShuffle, IconBoxMultiple, IconKey, IconLink } from '@tabler/icons-react';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { clusterRoute } from '../../kernel/routing/roots.ts';
import { CreateExchangeForm } from './CreateExchangeForm.tsx';
import { CreateQueueForm } from './CreateQueueForm.tsx';
import { ExchangeBindings, PublishToExchange, TestRoutingFrom } from './PublishToExchange.tsx';
import { QueuePanel } from './QueuePanel.tsx';
import { validateFilterSearch } from './search.ts';

const view = <K extends string>(feature: string, load: () => Promise<Record<K, () => React.ReactNode>>, name: K) =>
  lazyFeatureView('rabbitmq', load, name, feature);

const bindingsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'rabbitmq/bindings',
  component: view(FEATURE.rabbitmqBindings, () => import('./BindingsView.tsx'), 'BindingsView'),
  validateSearch: validateFilterSearch,
});

const linksRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'rabbitmq/links',
  component: view(FEATURE.rabbitmqLinks, () => import('./LinksView.tsx'), 'LinksView'),
  validateSearch: validateFilterSearch,
});

const vhostsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'rabbitmq/vhosts',
  component: view(FEATURE.rabbitmqVhosts, () => import('./VhostsView.tsx'), 'VhostsView'),
});

const policiesRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'rabbitmq/policies',
  component: view(FEATURE.rabbitmqPolicies, () => import('./PoliciesView.tsx'), 'PoliciesView'),
  validateSearch: validateFilterSearch,
});

const permissionsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'rabbitmq/permissions',
  component: view(FEATURE.rabbitmqPermissions, () => import('./PermissionsView.tsx'), 'PermissionsView'),
  validateSearch: validateFilterSearch,
});

/**
 * RabbitMQ (ADR-0222): the nodes with their alarms and partitions, bindings, shovels and federation links, virtual
 * hosts, policies and permissions, and the queue, publish and create contributions to the shared screens. Every
 * change is previewed first and every destructive one is held. Another system's cluster answers these addresses
 * with the not-found page.
 */
export const rabbitmqFeature = defineFeature({
  contract: CONTRACT,
  id: 'rabbitmq',
  routes: { cluster: [bindingsRoute, linksRoute, vhostsRoute, policiesRoute, permissionsRoute] },
  nav: [
    {
      group: 'messaging',
      order: 30,
      label: 'Bindings',
      icon: IconLink,
      path: 'rabbitmq/bindings',
      keeps: ['vhost', 'source', 'destination'],
      feature: FEATURE.rabbitmqBindings,
      permission: 'destination:read',
    },
    {
      group: 'messaging',
      order: 35,
      label: 'Shovels and federation',
      icon: IconArrowsShuffle,
      path: 'rabbitmq/links',
      keeps: ['vhost'],
      feature: FEATURE.rabbitmqLinks,
      permission: 'destination:read',
    },
    {
      group: 'configuration',
      order: 20,
      label: 'Virtual hosts',
      icon: IconBoxMultiple,
      path: 'rabbitmq/vhosts',
      feature: FEATURE.rabbitmqVhosts,
      permission: 'namespace:read',
    },
    {
      group: 'configuration',
      order: 30,
      label: 'Policies',
      icon: IconAdjustmentsHorizontal,
      path: 'rabbitmq/policies',
      keeps: ['vhost'],
      feature: FEATURE.rabbitmqPolicies,
      permission: 'policy:read',
    },
    {
      group: 'configuration',
      order: 40,
      label: 'Permissions',
      icon: IconKey,
      path: 'rabbitmq/permissions',
      keeps: ['vhost', 'user'],
      feature: FEATURE.rabbitmqPermissions,
      permission: 'access-rule:read',
    },
  ],
  slots: {
    'subscription.detail.panels': [
      { id: 'rabbitmq.queue', order: 20, feature: FEATURE.systemRabbitmq, Component: QueuePanel },
    ],
    'destination.actions': [
      {
        id: 'rabbitmq.publish',
        order: 10,
        section: 'open',
        feature: FEATURE.systemRabbitmq,
        Component: PublishToExchange,
      },
      {
        id: 'rabbitmq.bindings',
        order: 20,
        section: 'open',
        feature: FEATURE.systemRabbitmq,
        Component: ExchangeBindings,
      },
      {
        id: 'rabbitmq.routing.test',
        order: 30,
        section: 'open',
        feature: FEATURE.systemRabbitmq,
        Component: TestRoutingFrom,
      },
    ],
    'subscriptions.create': [
      { id: 'rabbitmq.queue.create', order: 10, feature: FEATURE.systemRabbitmq, Component: CreateQueueForm },
    ],
    'destinations.create': [
      { id: 'rabbitmq.exchange.create', order: 10, feature: FEATURE.systemRabbitmq, Component: CreateExchangeForm },
    ],
  },
});
