import { IconChartLine } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { clusterRoute } from '../../kernel/routing/roots.ts';
import { lazyFeatureView, lazySlot } from '../../kernel/routing/lazy.tsx';
import { carriesWindow, readWindow, type TimeWindow } from '../../kernel/time/window.ts';
import { OpenSubscriptionHistory } from './rowActions.tsx';

export interface MetricsSearch extends TimeWindow {
  /** Subscription name to scope the series to; absent means cluster-wide. */
  subject?: string;
  /** `node`: a subscription's series also broken down per broker node. Ignored without a subscription. */
  split?: 'node';
}

function validateMetricsSearch(raw: Record<string, unknown>): MetricsSearch {
  const out: MetricsSearch = {};
  if (typeof raw.subject === 'string' && raw.subject) out.subject = raw.subject;
  if (raw.split === 'node') out.split = 'node';
  const window = readWindow(raw);
  // A chart has two ends: a window open at one of them is not one it can draw.
  return window?.range || (window?.from && window.to) ? { ...out, ...window } : out;
}

const metricsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'metrics',
  component: lazyFeatureView('metrics', () => import('./MetricsView.tsx'), 'MetricsView'),
  validateSearch: validateMetricsSearch,
  search: { middlewares: [carriesWindow()] },
});

/** Time series of depth, throughput and consumers, cluster-wide and per subscription. */
export const metricsFeature = defineFeature({
  contract: CONTRACT,
  id: 'metrics',
  routes: { cluster: [metricsRoute] },
  nav: [
    {
      group: 'observe',
      order: 20,
      label: 'Metrics',
      icon: IconChartLine,
      path: 'metrics',
      keeps: ['range', 'from', 'to'],
      hotkey: 'm',
      permission: 'cluster:read',
    },
  ],
  slots: {
    'subscription.actions': [{ id: 'metrics.history', order: 30, section: 'open', Component: OpenSubscriptionHistory }],
    'subscription.detail.panels': [
      {
        id: 'metrics-subscription-history',
        order: 10,
        Component: lazySlot(() => import('./SubscriptionHistoryPanels.tsx'), 'SubscriptionHistoryPanels'),
      },
    ],
    'alert.subject.panels': [
      {
        id: 'metrics-alert-history',
        order: 10,
        Component: lazySlot(() => import('./SubscriptionHistoryPanels.tsx'), 'SubscriptionHistoryPanels'),
      },
    ],
    'flow.selection.panels': [
      {
        id: 'metrics.node-split',
        order: 10,
        Component: lazySlot(() => import('./NodeSplitPanels.tsx'), 'NodeSplitPanels'),
      },
    ],
  },
});
