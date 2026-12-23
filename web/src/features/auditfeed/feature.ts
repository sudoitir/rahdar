import { createRoute, redirect } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView, lazySlot } from '../../kernel/routing/lazy.tsx';
import { rootRoute } from '../../kernel/routing/roots.ts';
import { holdSearch } from './holds.ts';

/** The holds are a section of Administration; the address above one leads there. */
const holdsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/legal-holds',
  beforeLoad: () => {
    throw redirect({ to: '/admin', search: { tab: 'legal-holds' }, replace: true } as never);
  },
});

const newHoldRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/legal-holds/new',
  component: lazyFeatureView('auditfeed', () => import('./NewHoldPage.tsx'), 'NewHoldPage'),
  validateSearch: holdSearch,
});

const holdRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/legal-holds/$holdId',
  component: lazyFeatureView('auditfeed', () => import('./HoldPage.tsx'), 'HoldPage'),
});

/** What keeps the audit trail whole for the installation: the records that legal holds keep past the retention. */
export const auditfeedFeature = defineFeature({
  contract: CONTRACT,
  id: 'auditfeed',
  routes: { root: [holdsRoute, newHoldRoute, holdRoute] },
  slots: {
    'admin.tabs': [
      {
        id: 'legal-holds',
        order: 10,
        title: 'Legal holds',
        group: 'audit',
        Component: lazySlot(() => import('./HoldsPanel.tsx'), 'HoldsPanel', '20rem'),
      },
    ],
  },
});
