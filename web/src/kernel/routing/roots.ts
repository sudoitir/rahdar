import { createElement, type ComponentType, type ReactElement } from 'react';
import { createRootRoute, createRoute, lazyRouteComponent, redirect } from '@tanstack/react-router';

import { LoginView } from '../auth/LoginView.tsx';
import type { ModuleId } from '../feature.ts';
import { operationsSearch } from '../operations/search.ts';
import { PluginUnavailable } from '../plugins/PluginUnavailable.tsx';
import { ClusterLayout } from '../shell/ClusterLayout.tsx';
import { FeatureGate } from '../shell/FeatureGate.tsx';
import { HomeView } from '../shell/HomeView.tsx';
import { RootLayout } from '../shell/RootLayout.tsx';
import { parseGallerySearch } from '../../ui/gallery/registry.ts';
import { carriesWindow } from '../time/window.ts';
import { savedSearch } from '../views/address.ts';
import { keepScalarParams } from './search.ts';

/** The root every page renders inside: the shell. A feature's `routes.root` are its children. */
export const rootRoute = createRootRoute({
  component: RootLayout,
  validateSearch: savedSearch,
});

/** One cluster's layout. A feature's `routes.cluster` are its children. */
export const clusterRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'clusters/$clusterId',
  component: ClusterLayout,
});

/** The estate's Dashboard: what the features contribute for it. */
const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  component: HomeView,
  validateSearch: keepScalarParams,
  search: { middlewares: [carriesWindow({ relative: true })] },
});

const loginRoute = createRoute({ getParentRoute: () => rootRoute, path: 'login', component: LoginView });

/**
 * The open tab is an `admin.tabs` contribution's id; the page falls back to the first tab for any
 * other. `plugin` is the plugin whose details are open on the Plugins tab; `upload` reopens an
 * inspected upload's review, which is where a single-sign-on step-up returns to. `view` is the Data
 * tab's open view, or the released legal holds. `team` is the team open on the Teams tab, and `teamTab` the section of it; `teamQ` and
 * `teamSort` filter and sort the list of teams.
 */
const adminRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'admin',
  component: lazyRouteComponent(() => import('../shell/AdminView.tsx'), 'AdminView'),
  validateSearch: (
    raw: Record<string, unknown>,
  ): {
    tab?: string;
    plugin?: string;
    upload?: string;
    view?: 'retention' | 'health' | 'released';
    team?: string;
    teamTab?: string;
    teamQ?: string;
    teamSort?: string;
  } => ({
    ...(typeof raw.tab === 'string' && raw.tab ? { tab: raw.tab } : {}),
    ...(typeof raw.plugin === 'string' && raw.plugin ? { plugin: raw.plugin } : {}),
    ...(typeof raw.upload === 'string' && /^[0-9a-f]{64}$/.test(raw.upload) ? { upload: raw.upload } : {}),
    ...(raw.view === 'retention' || raw.view === 'health' || raw.view === 'released' ? { view: raw.view } : {}),
    ...(typeof raw.team === 'string' && raw.team ? { team: raw.team } : {}),
    ...(typeof raw.teamTab === 'string' && raw.teamTab ? { teamTab: raw.teamTab } : {}),
    ...(typeof raw.teamQ === 'string' && raw.teamQ ? { teamQ: raw.teamQ } : {}),
    ...(typeof raw.teamSort === 'string' && raw.teamSort ? { teamSort: raw.teamSort } : {}),
  }),
});

const accountRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'account',
  component: lazyRouteComponent(() => import('../shell/AccountView.tsx'), 'AccountView'),
});

/**
 * The design system shown in the product (ADR-0249), open to every signed-in user: it holds no data. `part` and `state`
 * are the part and its state, validated against the gallery's own list, so an unknown one falls back to the first.
 */
const designSystemRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'design-system',
  component: lazyRouteComponent(() => import('../shell/DesignSystemView.tsx'), 'DesignSystemView'),
  validateSearch: parseGallerySearch,
});

/** The signed-in user's notices; `filter=unread` narrows them to the unread ones. */
const inboxRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'inbox',
  component: lazyRouteComponent(() => import('../inbox/InboxView.tsx'), 'InboxView'),
  validateSearch: (raw: Record<string, unknown>): { filter?: 'unread' } =>
    raw.filter === 'unread' ? { filter: 'unread' } : {},
});

/** Approval requests: those waiting for the user's decision, or with `tab=mine` the user's own. */
const operationsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'operations',
  component: lazyRouteComponent(() => import('../operations/OperationsView.tsx'), 'OperationsView'),
  validateSearch: operationsSearch,
});

/** One operation's page, which every held outcome links to (`ui/held.ts`). */
const operationRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'operations/$id',
  component: lazyRouteComponent(() => import('../operations/OperationView.tsx'), 'OperationView'),
});

/** Where approval requests were before they were operations: notices already sent and plugins still link here. */
const approvalsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'approvals',
  validateSearch: (raw: Record<string, unknown>): { tab?: 'mine' } => (raw.tab === 'mine' ? { tab: 'mine' } : {}),
  beforeLoad: ({ search }) => {
    throw redirect({ to: '/operations', search: { tab: search.tab ?? 'waiting' }, replace: true } as never);
  },
});

const approvalRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'approvals/$id',
  beforeLoad: ({ params }) => {
    throw redirect({ to: '/operations/$id', params: { id: params.id }, replace: true } as never);
  },
});

/**
 * Every address under a plugin's `p/<id>/` that none of its own routes answer — including every
 * address of a plugin that is not running — explains why (ADR-0100). A plugin's own routes are
 * more specific, so they always win.
 */
const pluginRootFallback = createRoute({
  getParentRoute: () => rootRoute,
  path: 'p/$pluginId/$',
  component: PluginUnavailable,
});

export const pluginClusterFallback = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'p/$pluginId/$',
  component: PluginUnavailable,
});

/** The shell's own pages, beside the cluster layout. */
export const shellRoutes = [
  indexRoute,
  loginRoute,
  adminRoute,
  accountRoute,
  designSystemRoute,
  inboxRoute,
  operationsRoute,
  operationRoute,
  approvalsRoute,
  approvalRoute,
  pluginRootFallback,
];

/** A feature's view, or the page explaining that the feature is disabled on this installation (feature-modules spec). */
export function featureView(feature: ModuleId, View: ComponentType): () => ReactElement {
  return function FeatureView() {
    // oxlint-disable-next-line react/no-children-prop -- a .ts file has no JSX, and the gate requires its children
    return createElement(FeatureGate, { feature, children: createElement(View) });
  };
}
