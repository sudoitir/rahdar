import { useEffect, useRef } from 'react';
import type { SpotlightActionGroupData } from '@mantine/spotlight';
import { useLocation, useNavigate } from '@tanstack/react-router';

import { sameViewOn, useCurrentView } from '../../kernel/nav/currentView.ts';
import { useEstateClusters } from '../../kernel/clusters/estateClusters.ts';
import { useFeatures } from '../../kernel/features.ts';
import { viewsOf } from '../../kernel/registry.ts';

/**
 * The command palette's Clusters group: every registered cluster, opening on the view the operator is
 * on with its filter and time (ADR-0109), or on its overview from outside any cluster.
 */
export function ClusterPalette({ report }: { report: (groups: SpotlightActionGroupData[]) => void }) {
  const { data: clusters } = useEstateClusters();
  const features = useFeatures();
  const navigate = useNavigate();
  const view = useCurrentView();
  const { search } = useLocation();
  // Read when a cluster is chosen: the list does not depend on it, and reporting it again draws the palette again.
  const latest = useRef(search);
  useEffect(() => {
    latest.current = search;
  });

  useEffect(() => {
    const kindViews = viewsOf(features, 'plugin');
    report([
      {
        group: 'Clusters',
        actions: (clusters ?? []).map((c) => {
          const only = c.place === 'plugin' ? kindViews : undefined;
          const what = c.nodeCount === null ? c.system : `${c.nodeCount} node${c.nodeCount === 1 ? '' : 's'}`;
          const keepsView = sameViewOn(c.id, view, {}, c.features, only).to !== `/clusters/${c.id}`;
          return {
            id: `cluster-${c.id}`,
            label: c.name,
            description:
              view?.item && keepsView && view.clusterId !== c.id
                ? `${view.item.label} on this cluster · ${what}`
                : what,
            onClick: () => {
              const place = sameViewOn(c.id, view, latest.current, c.features, only);
              void navigate({ to: place.to, search: place.search as never });
            },
          };
        }),
      },
    ]);
  }, [clusters, features, navigate, report, view]);

  return null;
}
