import { createRoute, redirect } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView, lazySlot } from '../../kernel/routing/lazy.tsx';
import { rootRoute } from '../../kernel/routing/roots.ts';
import { comparedSearch, startSearch } from './search.ts';

/** The policies are a section of Administration; the address above a policy leads there. */
const policiesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/approvals',
  beforeLoad: () => {
    throw redirect({ to: '/admin', search: { tab: 'approvals' }, replace: true } as never);
  },
});

const newPolicyRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/approvals/new',
  component: lazyFeatureView('approvals', () => import('./PolicyFormPage.tsx'), 'NewPolicyPage'),
  validateSearch: startSearch,
});

const importRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/approvals/import',
  component: lazyFeatureView('approvals', () => import('./ImportPage.tsx'), 'ImportPage'),
});

const policyRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/approvals/$policyId',
  component: lazyFeatureView('approvals', () => import('./PolicyPage.tsx'), 'PolicyPage'),
  validateSearch: comparedSearch,
});

const editPolicyRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin/approvals/$policyId/edit',
  component: lazyFeatureView('approvals', () => import('./PolicyFormPage.tsx'), 'EditPolicyPage'),
});

/** Which changes need a second person: the policies, each on a page of its own, under Administration. */
export const approvalsFeature = defineFeature({
  contract: CONTRACT,
  id: 'approvals',
  routes: { root: [policiesRoute, newPolicyRoute, importRoute, policyRoute, editPolicyRoute] },
  slots: {
    'admin.tabs': [
      {
        id: 'approvals',
        order: 28,
        title: 'Approvals',
        group: 'access',
        Component: lazySlot(() => import('./PoliciesPanel.tsx'), 'PoliciesPanel', '20rem'),
      },
    ],
  },
});
