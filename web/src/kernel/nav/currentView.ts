import { useMemo } from 'react';
import { useLocation } from '@tanstack/react-router';

import type { NavContribution, RahdarFeature } from '../feature.ts';
import { useFeatures } from '../features.ts';
import { NAV_GROUPS } from './groups.ts';
import { clusterViewPath } from './viewPath.ts';

export interface CurrentView {
  clusterId: string;
  /** The navigation entry the address is under, when there is one. */
  item?: NavContribution;
  /** Its group's label. */
  groupLabel?: string;
  /** The address is the view itself, not a page below it: there the search is the view's own. */
  own: boolean;
}

/** An address, as `navigate` takes it. */
export interface Place {
  to: string;
  search: Record<string, unknown>;
}

/** `/clusters/new` is the registration page, not a cluster with the id "new". */
const CLUSTER_PATH = /^\/clusters\/(?!new(?:\/|$))([^/]+)(?:\/(.*))?$/;

function trimTrailingSlashes(path: string): string {
  let end = path.length;
  while (end > 0 && path[end - 1] === '/') end -= 1;
  return path.slice(0, end);
}

/** The part of an address below its cluster: `settings`, or nothing for the cluster's own address. */
export function clusterSubPath(pathname: string): string {
  return trimTrailingSlashes(CLUSTER_PATH.exec(pathname)?.[2] ?? '');
}

/**
 * Which cluster view an address is under (ADR-0109): the navigation entry whose path is the longest
 * prefix of the path after `/clusters/<id>/`, so a subscription's message browser is under Subscriptions and a
 * bulk run under Bulk runs. Null outside any cluster.
 */
export function matchView(pathname: string, features: RahdarFeature[]): CurrentView | null {
  const match = CLUSTER_PATH.exec(pathname);
  if (!match) return null;
  const clusterId = decodeURIComponent(match[1]);
  const rest = clusterSubPath(pathname);
  const item = features
    .flatMap((f) => f.nav ?? [])
    .filter((n) => rest === n.path || rest.startsWith(`${n.path}/`))
    .sort((a, b) => b.path.length - a.path.length)[0];
  const groupLabel = item ? NAV_GROUPS.find((g) => g.id === item.group)?.label : undefined;
  return { clusterId, item, groupLabel, own: item?.path === rest };
}

export function useCurrentView(): CurrentView | null {
  const { pathname } = useLocation();
  const features = useFeatures();
  return useMemo(() => matchView(pathname, features), [pathname, features]);
}

/**
 * The address of the same view on another cluster (ADR-0109): an operator comparing two clusters stays on Subscriptions,
 * with the same filter, sort and time (`NavContribution.keeps`). Without a current view, or when the other cluster
 * cannot do the view's feature or has no such view, the cluster's landing page.
 */
export function sameViewOn(
  clusterId: string,
  view: CurrentView | null,
  search: Readonly<Record<string, unknown>>,
  /** The other cluster's feature states, by id (`ClusterSummary.features`). */
  features?: Readonly<Record<string, string>>,
  /** The only views the other cluster has, for one whose kind a plugin adds. */
  only?: readonly NavContribution[],
): Place {
  const item = view?.item;
  const state = item?.feature ? features?.[item.feature] : undefined;
  if (
    !item ||
    (only && !only.some((other) => other.path === item.path)) ||
    state === 'UNAVAILABLE' ||
    state === 'NOT_APPLICABLE'
  ) {
    return { to: `/clusters/${clusterId}`, search: {} };
  }
  // The open saved view goes along: it is of the page, whichever cluster shows it.
  const kept = view.own && item.keeps ? [...item.keeps, 'saved'].filter((key) => search[key] !== undefined) : [];
  return {
    to: clusterViewPath(clusterId, item.path),
    search: Object.fromEntries(kept.map((key) => [key, search[key]])),
  };
}
