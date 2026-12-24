import { useEffect } from 'react';
import type { SpotlightActionGroupData } from '@mantine/spotlight';
import { useLocation, useNavigate } from '@tanstack/react-router';

import { sameViewOn, useCurrentView } from '../../kernel/nav/currentView.ts';
import { useClusters } from './api.ts';

/**
 * The command palette's Clusters group: every registered cluster, opening on the view the operator is
 * on with its filter and time (ADR-0109), or on its overview from outside any cluster.
 */
export function ClusterPalette({ report }: { report: (groups: SpotlightActionGroupData[]) => void }) {
  const clusters = useClusters();
  const navigate = useNavigate();
  const view = useCurrentView();
  const { search } = useLocation();

  useEffect(() => {
    report([
      {
        group: 'Clusters',
        actions: (clusters.data ?? []).map((c) => {
          const nodes = `${c.nodeCount} node${c.nodeCount === 1 ? '' : 's'}`;
          const place = sameViewOn(c.id, view, search, c.features);
          const keepsView = place.to !== `/clusters/${c.id}`;
          return {
            id: `cluster-${c.id}`,
            label: c.name,
            description:
              view?.item && keepsView && view.clusterId !== c.id
                ? `${view.item.label} on this cluster · ${nodes}`
                : nodes,
            onClick: () => navigate({ to: place.to, search: place.search as never }),
          };
        }),
      },
    ]);
  }, [clusters.data, navigate, report, view, search]);

  return null;
}
