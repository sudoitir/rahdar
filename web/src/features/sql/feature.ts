import { IconSearch } from '@tabler/icons-react';
import { createRoute, redirect } from '@tanstack/react-router';

import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { request } from '../../kernel/api/request.ts';
import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { clusterRoute, rootRoute } from '../../kernel/routing/roots.ts';
import { formatSearchFragment } from './searchFragment.ts';
import { IndexSection } from './sections.tsx';

/** Message search across the estate (ADR-0273). It has no search parameters: the fragment holds the query. */
const searchRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'search',
  component: lazyFeatureView('sql', () => import('./SearchView.tsx'), 'SearchView'),
});

/** The query an old cluster address opens with: everything on that cluster, written by the cluster's name. */
export function clusterSearchQuery(clusterName: string): string {
  return `SELECT * FROM "*" WHERE cluster = '${clusterName.replaceAll("'", "''")}'`;
}

/**
 * The former cluster SQL address. It leads to Message search with the cluster written into the query and does not
 * run it. A cluster whose name cannot be read opens the empty page.
 */
const legacyClusterRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'sql',
  beforeLoad: async ({ params }) => {
    const { clusterId } = params as { clusterId: string };
    const name = await request<{ name: string }>(`/clusters/${encodeURIComponent(clusterId)}`)
      .then((cluster) => cluster.name)
      .catch(() => undefined);
    throw redirect({
      to: '/search',
      hash: formatSearchFragment({ q: name ? clusterSearchQuery(name) : '' }),
      replace: true,
    });
  },
});

/** Message search over every cluster the viewer may read, and the message index it can search after consumption. */
export const sqlFeature = defineFeature({
  contract: CONTRACT,
  id: 'sql',
  routes: { root: [searchRoute], cluster: [legacyClusterRoute] },
  estateNav: [
    {
      group: 'messaging',
      // After Subscriptions, which holds order 10 in this group.
      order: 20,
      label: 'Message search',
      icon: IconSearch,
      path: 'search',
      hotkey: 'w',
    },
  ],
  slots: {
    'settings.sections': [
      {
        id: 'sql-index',
        order: 60,
        group: 'cluster',
        feature: FEATURE.sqlIndex,
        title: 'Message index',
        Component: IndexSection,
      },
    ],
  },
});
