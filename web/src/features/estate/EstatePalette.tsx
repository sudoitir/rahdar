import { useEffect } from 'react';
import { useNavigate } from '@tanstack/react-router';

import type { PaletteSource } from '../../kernel/feature.ts';
import { useEstateFind, type EstateFindItem } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

/** Where a match opens: a subscription's view or a destination's, on the cluster it belongs to, narrowed to its name. */
function viewOf(item: EstateFindItem): string {
  return `/clusters/${item.cluster.id}/${item.kind === 'subscription' ? 'subscriptions' : 'destinations'}`;
}

/**
 * The command palette's "Across clusters" group, on every page: the destinations and subscriptions whose name
 * matches what is typed, on every cluster the viewer may read, each opening its own cluster's view of it. It reads
 * Rahdar's own cache (never a broker), and only while the palette is open with two characters typed. What did not
 * fit is counted, with a way to the full list.
 */
export const EstatePalette: PaletteSource = ({ query, opened, report }) => {
  const searching = opened && query.length >= 2;
  const find = useEstateFind(query, searching);
  const navigate = useNavigate();

  useEffect(() => {
    if (!searching || !find.data || find.isPlaceholderData) {
      report([]);
      return;
    }
    const { items, truncated } = find.data;
    report([
      {
        group: 'Across clusters',
        actions: [
          ...items.map((item) => ({
            id: `estate-find-${item.kind}-${item.cluster.id}-${item.destination ?? ''}-${item.name}`,
            label: item.name,
            description: `${item.kindLabel} · ${item.cluster.name}${item.destination && item.destination !== item.name ? ` · on ${item.destination}` : ''}`,
            // The query itself, so the palette's own filter keeps what the server already matched.
            keywords: [query, item.name, item.cluster.name],
            onClick: () => void navigate({ to: viewOf(item), search: { q: item.name } }),
          })),
          ...(truncated > 0
            ? [
                {
                  id: 'estate-find-more',
                  label: `${formatNumber(truncated)} more match across clusters. Show all subscriptions matching "${query}"`,
                  keywords: [query],
                  onClick: () => void navigate({ to: '/subscriptions', search: { q: query } }),
                },
              ]
            : []),
        ],
      },
    ]);
  }, [searching, query, find.data, find.isPlaceholderData, navigate, report]);

  return null;
};
