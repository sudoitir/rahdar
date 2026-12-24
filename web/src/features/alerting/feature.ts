import { IconBell } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { clusterKey } from '../../kernel/api/request.ts';
import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { clusterRoute, rootRoute } from '../../kernel/routing/roots.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { carriesWindow, readWindow, type TimeWindow } from '../../kernel/time/window.ts';
import { keys } from './api.ts';
import { estateAlertsSearch } from './estateAlertsSearch.ts';
import { FiringBadge } from './FiringBadge.tsx';
import { FiringNodeMark } from './FiringNodeMark.tsx';
import { FiringTotal } from './FiringTotal.tsx';
import { ApprovalNotices } from './ApprovalNotices.tsx';
import { ChannelsSection } from './sections.tsx';

const alertsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'alerts',
  component: lazyFeatureView('alerting', () => import('./AlertsView.tsx'), 'AlertsView'),
  validateSearch: (
    raw: Record<string, unknown>,
  ): TimeWindow & { tab?: 'firing' | 'history' | 'rules' | 'maintenance' } => {
    // Only the history is of a time; the other tabs are the present.
    if (raw.tab === 'history') return { tab: 'history', ...readWindow(raw) };
    return raw.tab === 'firing' || raw.tab === 'rules' || raw.tab === 'maintenance' ? { tab: raw.tab } : {};
  },
  search: { middlewares: [carriesWindow({ when: (search) => search.tab === 'history' })] },
});

/** The estate's Alerts: what is firing across every cluster the viewer may read (ADR-0235). */
const estateAlertsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'alerts',
  component: lazyFeatureView('alerting', () => import('./EstateAlertsView.tsx'), 'EstateAlertsView'),
  validateSearch: estateAlertsSearch,
});

/** One alert, whichever cluster it is on: what a notification links to. */
const alertRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'alerts/$seq',
  component: lazyFeatureView('alerting', () => import('./AlertPage.tsx'), 'AlertPage'),
});

/** Alert rules, what is firing and its history, and the channels a firing is sent to. */
export const alertingFeature = defineFeature({
  contract: CONTRACT,
  id: 'alerting',
  routes: { root: [estateAlertsRoute, alertRoute], cluster: [alertsRoute] },
  estateNav: [
    {
      group: 'overview',
      order: 20,
      label: 'Alerts',
      icon: IconBell,
      path: 'alerts',
      keeps: ['cluster', 'view'],
      hotkey: 'l',
    },
  ],
  nav: [
    {
      group: 'observe',
      order: 30,
      label: 'Alerts',
      icon: IconBell,
      path: 'alerts',
      keeps: ['tab', 'range', 'from', 'to'],
      hotkey: 'l',
      permission: 'alert:read',
      Badge: FiringBadge,
    },
  ],
  slots: {
    'shell.header': [{ id: 'alerting-firing-total', order: 10, Component: FiringTotal }],
    'topology.node.marks': [{ id: 'alerting-firing', order: 10, Component: FiringNodeMark }],
    'estate.settings.sections': [
      {
        id: 'alerting-channels',
        order: 70,
        group: 'rahdar',
        title: 'Notification channels',
        Component: ChannelsSection,
      },
      {
        id: 'alerting-approval-notices',
        order: 71,
        group: 'rahdar',
        title: 'Approval notices',
        Component: ApprovalNotices,
      },
    ],
  },
  streamTopics: {
    alerts: ({ clusterId, invalidate }) => {
      invalidate(clusterKey(clusterId, 'alerts'));
      invalidate(keys.firingCounts);
    },
  },
});
