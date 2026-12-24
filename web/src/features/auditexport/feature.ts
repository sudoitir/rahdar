import { createRoute, redirect } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView, lazySlot } from '../../kernel/routing/lazy.tsx';
import { rootRoute } from '../../kernel/routing/roots.ts';

/** The destinations are a section of Administration; the address above one leads there. */
const destinationsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/audit-destinations',
  beforeLoad: () => {
    throw redirect({ to: '/admin', search: { tab: 'destinations' }, replace: true } as never);
  },
});

const newDestinationRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/audit-destinations/new',
  component: lazyFeatureView('auditexport', () => import('./DestinationForm.tsx'), 'NewDestinationPage'),
  validateSearch: ({ kind }: Record<string, unknown>) => (typeof kind === 'string' ? { kind } : {}),
});

const destinationRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/audit-destinations/$destinationId',
  component: lazyFeatureView('auditexport', () => import('./DestinationPage.tsx'), 'DestinationPage'),
});

const editDestinationRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/audit-destinations/$destinationId/edit',
  component: lazyFeatureView('auditexport', () => import('./DestinationForm.tsx'), 'EditDestinationPage'),
});

/**
 * Administration, Audit trail: whether somebody can show that the trail is as it was written (ADR-0306), and the
 * security tools that receive it (ADR-0307).
 */
export const auditexportFeature = defineFeature({
  contract: CONTRACT,
  id: 'auditexport',
  routes: { root: [destinationsRoute, newDestinationRoute, destinationRoute, editDestinationRoute] },
  slots: {
    'admin.tabs': [
      {
        id: 'integrity',
        order: 5,
        title: 'Integrity',
        group: 'audit',
        Component: lazySlot(() => import('./IntegrityPanel.tsx'), 'IntegrityPanel', '20rem'),
      },
      {
        id: 'destinations',
        order: 7,
        title: 'Destinations',
        group: 'audit',
        Component: lazySlot(() => import('./DestinationsPanel.tsx'), 'DestinationsPanel', '20rem'),
      },
    ],
  },
});
