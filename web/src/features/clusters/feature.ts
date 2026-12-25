import { IconLayoutDashboard, IconServer2, IconSettings, IconSitemap } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { clusterKey } from '../../kernel/api/request.ts';
import { clusterRoute, rootRoute } from '../../kernel/routing/roots.ts';
import { lazyFeatureView, lazySlot } from '../../kernel/routing/lazy.tsx';
import { keys } from './api.ts';
import { ClusterHeader } from './ClusterHeader.tsx';
import { ClusterPalette } from './ClusterPalette.tsx';
import { registerSearch } from './registration/draft.ts';
import { RemoveClusterSection } from './RemoveClusterSection.tsx';
import { ClusterSwitcher } from './ClusterSwitcher.tsx';
import { KindClusterRows } from './kinds/KindClusterRows.tsx';
import { ConnectionSection } from './ClusterSettings.tsx';
import { SupportedFeatures } from './SupportedFeatures.tsx';
import { CertificatesPanel } from './CertificatesPanel.tsx';
import { EnvironmentsPanel } from './EnvironmentsPanel.tsx';
import { validateTopologySearch } from './topologySearch.ts';

/** The lists that say what the brokers leave out for the account, by the start of their query keys. */
const SHORT_LISTS = [
  ['destinations'],
  ['subscriptions'],
  ['consumers'],
  ['channels'],
  ['connections'],
  ['producers'],
  ['routes'],
  ['kafka', 'groups'],
  ['kafka', 'transactions'],
  ['kafka', 'replication'],
  ['rabbitmq', 'bindings'],
  ['rabbitmq', 'policies'],
  ['rabbitmq', 'shovels'],
  ['rabbitmq', 'federation'],
  ['rabbitmq', 'vhosts'],
  ['consumer-health'],
  ['dead-letters'],
];

const topologyRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'topology',
  validateSearch: validateTopologySearch,
  component: lazyFeatureView('clusters', () => import('./TopologyView.tsx'), 'TopologyView'),
});

/** A cluster's own Settings: its connection, capabilities and removal (ADR-0235). */
const clusterSettingsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'settings',
  component: lazyFeatureView('clusters', () => import('./ClusterSettingsPage.tsx'), 'ClusterSettingsPage'),
  validateSearch: (raw: Record<string, unknown>): { tab?: string } =>
    typeof raw.tab === 'string' && raw.tab ? { tab: raw.tab } : {},
});

/** The estate's Clusters page: every cluster, and the way to register one (ADR-0235). */
const clustersRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'clusters',
  component: lazyFeatureView('clusters', () => import('./EstateView.tsx'), 'ClustersPage'),
});

/** Registering a cluster: a page of its own outside any cluster, with the system and what a link fills in in its address. */
const registerRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'clusters/new',
  validateSearch: registerSearch,
  component: lazyFeatureView('clusters', () => import('./RegisterClusterPage.tsx'), 'RegisterClusterPage'),
});

/** Registered clusters, their topology and environments: the platform every other feature works on. */
export const clustersFeature = defineFeature({
  contract: CONTRACT,
  id: 'clusters',
  routes: { root: [clustersRoute, registerRoute], cluster: [topologyRoute, clusterSettingsRoute] },
  nav: [
    {
      group: 'observe',
      order: 5,
      label: 'Topology',
      icon: IconSitemap,
      path: 'topology',
      keeps: ['view', 'sort'],
      hotkey: 't',
      permission: 'cluster:read',
    },
    {
      group: 'configuration',
      order: 30,
      label: 'Settings',
      icon: IconSettings,
      path: 'settings',
      keeps: ['tab'],
      permission: 'cluster:read',
    },
  ],
  kindPages: [
    {
      group: 'observe',
      order: 1,
      label: 'Overview',
      icon: IconLayoutDashboard,
      path: '',
      hotkey: 'g',
      permission: 'cluster:read',
      View: lazySlot(() => import('./kinds/KindOverview.tsx'), 'KindOverview', '24rem'),
    },
    {
      group: 'configuration',
      order: 30,
      label: 'Settings',
      icon: IconSettings,
      path: 'settings',
      permission: 'cluster:read',
      View: lazySlot(() => import('./kinds/KindSettings.tsx'), 'KindSettings', '32rem'),
    },
  ],
  estateNav: [{ group: 'overview', order: 10, label: 'Clusters', icon: IconServer2, path: 'clusters', hotkey: 'c' }],
  palette: ClusterPalette,
  slots: {
    'shell.context': [{ id: 'clusters-switcher', order: 10, Component: ClusterSwitcher }],
    // Over the brokers' own dashboard: nothing while every one of them is well.
    'estate.dashboard': [{ id: 'clusters-of-plugins', order: 5, Component: KindClusterRows }],
    'cluster.header': [{ id: 'clusters-header', order: 10, Component: ClusterHeader }],
    'settings.sections': [
      {
        id: 'clusters-connection',
        order: 40,
        group: 'cluster',
        title: 'Connection',
        Component: ConnectionSection,
      },
      {
        id: 'supported-features',
        order: 50,
        group: 'cluster',
        title: 'Supported features',
        Component: SupportedFeatures,
      },
      // Last in the cluster's group, whatever other features contribute to it.
      {
        id: 'clusters-remove',
        order: 1000,
        group: 'cluster',
        title: 'Remove cluster',
        Component: RemoveClusterSection,
      },
    ],
    'admin.tabs': [
      { id: 'environments', order: 30, title: 'Environments', group: 'installation', Component: EnvironmentsPanel },
      { id: 'certificates', order: 35, title: 'Certificates', group: 'installation', Component: CertificatesPanel },
    ],
  },
  streamTopics: {
    topology: ({ clusterId, invalidate }) => {
      invalidate(keys.topology(clusterId));
      invalidate(keys.topologyGraph(clusterId));
    },
    health: ({ clusterId, invalidate }) => invalidate(keys.health(clusterId)),
    // What the cluster can do changed, or what its brokers hide from the account.
    features: ({ clusterId, invalidate }) => {
      for (const list of SHORT_LISTS) invalidate(clusterKey(clusterId, ...list));
    },
  },
});
