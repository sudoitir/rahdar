import { useMemo } from 'react';
import { useLocation } from '@tanstack/react-router';

import type { RahdarFeature } from '../feature.ts';
import { useFeatures } from '../features.ts';
import { matchView } from '../nav/currentView.ts';
import { matchEstate } from '../nav/estateNav.ts';
import { clusterViewPath } from '../nav/viewPath.ts';
import { readWindow, withoutWindow } from '../time/window.ts';

/** A page whose filter, sort and time can be saved as a view. */
export interface ViewPage {
  /** `cluster/subscriptions`, `estate/catalog`: the same on every cluster, so a view made on one opens on another. */
  id: string;
  label: string;
  /** The search values a view holds (`keeps`). */
  keeps: readonly string[];
}

type Search = Readonly<Record<string, unknown>>;

/** The page an address is, when it is a list with something to save; a page below it is not. */
export function matchViewPage(pathname: string, features: RahdarFeature[]): ViewPage | null {
  const view = matchView(pathname, features);
  if (view) {
    const { item, own } = view;
    return item?.keeps && own ? { id: `cluster/${item.path}`, label: item.label, keeps: item.keeps } : null;
  }
  const item = matchEstate(pathname, features)?.item;
  return item?.keeps && pathname.replace(/\/$/, '') === `/${item.path}`
    ? { id: `estate/${item.path}`, label: item.label, keeps: item.keeps }
    : null;
}

export function useViewPage(): ViewPage | null {
  const { pathname } = useLocation();
  const features = useFeatures();
  return useMemo(() => matchViewPage(pathname, features), [pathname, features]);
}

/** Where a view of `page` opens; undefined for a cluster's page while no cluster is open. */
export function addressOf(page: string, clusterId: string | undefined): string | undefined {
  if (page.startsWith('estate/')) return `/${page.slice('estate/'.length)}`;
  return clusterId ? clusterViewPath(clusterId, page.slice('cluster/'.length)) : undefined;
}

/** The part of a search a view of the page holds. */
export function heldSearch(search: Search, keeps: readonly string[]): Record<string, unknown> {
  return Object.fromEntries(
    [...keeps]
      .sort((a, b) => a.localeCompare(b))
      .filter((key) => search[key] !== undefined)
      .map((key) => [key, search[key]]),
  );
}

const inOrder = (_: string, value: unknown) =>
  value && typeof value === 'object' && !Array.isArray(value)
    ? Object.fromEntries(Object.entries(value).sort(([a], [b]) => a.localeCompare(b)))
    : value;

/** Whether two kept values are the same. The server does not keep the order of an object's keys. */
export const sameValue = (a: unknown, b: unknown) => JSON.stringify(a, inOrder) === JSON.stringify(b, inOrder);

/** Whether the page is asked for something else than the view asks. A view without a time does not mind which is shown. */
export function searchDiffers(view: Search, search: Search, keeps: readonly string[]): boolean {
  const asked = heldSearch(search, keeps);
  return !sameValue(heldSearch(view, keeps), readWindow(view) ? asked : withoutWindow(asked));
}
