import type { ComponentType } from 'react';
import type { SpotlightActionGroupData } from '@mantine/spotlight';
import type { Icon } from '@tabler/icons-react';
import type { AnyRoute } from '@tanstack/react-router';

import type { EstateNavGroupId } from './nav/estateGroups.ts';
import type { NavGroupId } from './nav/groups.ts';
import type { SlotContributions } from './slots.ts';

/** The extension contract version, shared with the backend's `Contract.VERSION` (ADR-0070). */
export const CONTRACT = 21;
/** The module ids the backend manifest reports. A frontend feature uses the same id as its backend module. */
export const FEATURE_IDS = [
  'security',
  'audit',
  'auditfeed',
  'settings',
  'lifecycle',
  'stream',
  'inbox',
  'approvals',
  'broker',
  'clusters',
  'estate',
  'governance',
  'scrape',
  'artemis',
  'mcp',
  'resources',
  'messages',
  'routing',
  'metrics',
  'overview',
  'alerting',
  'events',
  'rr',
  'sql',
  'brokerconfig',
  'flow',
  'triage',
  'bulk',
  'transfer',
  'setupreview',
  'unused',
  'sets',
  'requests',
  'boards',
  'kafka',
  'diagnostics',
  'auditexport',
  'apitokens',
  'plugins',
  'preferences',
  'views',
  'identity-local',
  'identity-oidc',
  'rabbitmq',
  'activemq',
] as const;

export type FeatureId = (typeof FEATURE_IDS)[number];

/**
 * An installed plugin's id, as its `plugin.json` declares it: lowercase kebab-case, vendor first,
 * at least two segments (ADR-0099). A plugin's routes, slot ids and topics are all namespaced by it.
 */
export type PluginId = `${string}-${string}`;

/** A built-in module or an installed plugin — whatever the manifest lists. */
export type ModuleId = FeatureId | PluginId;

/**
 * The routes a feature adds, each created with a kernel root from `routing/roots.ts` as its parent. The
 * composition root adds every installed feature's routes whether or not the feature is enabled, so a deep
 * link to a disabled feature reaches the page that explains it rather than a not-found.
 */
export interface RouteContributions {
  /** Pages outside any cluster, children of `rootRoute`. */
  root?: AnyRoute[];
  /** Views of one cluster, children of `clusterRoute`. */
  cluster?: AnyRoute[];
}

/** One view in a cluster's navigation and command palette. */
export interface NavContribution {
  group: NavGroupId;
  /** Position within the group; lower comes first. */
  order: number;
  label: string;
  icon: Icon;
  /** The view's path below `/clusters/$clusterId/`. */
  path: string;
  /**
   * The cluster feature the view needs (`FEATURE.kafkaSchemas`, ADR-0258). The navigation, the command palette and the
   * `g` letter offer the view only on a cluster whose ledger says it can do the feature, and the view's address
   * answers with "Not on this cluster" on one that cannot. Without it the view applies to every cluster.
   */
  feature?: string;
  /**
   * The permission the view reads with. Without it the entry stays visible and disabled,
   * and says why; the server enforces it regardless.
   */
  permission?: string;
  /**
   * The values of the view's search that mean the same on any cluster: a filter, the sort, the time. Switching cluster
   * keeps these and drops the rest, such as the open row, which names something of the cluster left behind. They are
   * also what a saved view of the page holds; a page without them has no saved views.
   */
  keeps?: readonly string[];
  /** Shown after the label, such as a count of what needs attention. */
  Badge?: ComponentType<{ clusterId: string }>;
  /**
   * The letter that, after `g`, goes to this view (ADR-0109). Unique among the built-in views; a
   * plugin's is ignored, so a plugin can never take a letter an operator already relies on.
   */
  hotkey?: string;
}

/** One way a global permission opens an estate entry, and the search the entry then carries. */
export interface EstateAccess {
  permission: string;
  search?: Record<string, unknown>;
}

/** One page in the estate's navigation and command palette (ADR-0235). */
export interface EstateNavContribution {
  group: EstateNavGroupId;
  /** Position within the group; lower comes first. */
  order: number;
  label: string;
  icon: Icon;
  /** The page's address below `/`, without the leading slash; empty for the Dashboard. */
  path: string;
  /**
   * The global permissions that open the entry, in order: the first one the viewer holds decides the search the
   * entry carries (an administrator's Administration opens on Users, a team administrator's on Teams). Without
   * any the entry stays visible and disabled, naming the first; without the list it is open to everyone signed in.
   */
  access?: readonly EstateAccess[];
  /** The values of the page's search a saved view holds: a filter, the sort. A page without them has no saved views. */
  keeps?: readonly string[];
  /** Shown after the label, such as a count of what needs attention. */
  Badge?: ComponentType;
  /**
   * The letter that, after `g` on an estate page, opens this page (ADR-0109). Unique among the built-in estate
   * entries; a plugin's is ignored.
   */
  hotkey?: string;
}

/**
 * A feature's command-palette groups. It is rendered inside the palette, so it may use hooks, and calls
 * `report` whenever its groups change; `clusterId` is the cluster in view, if there is one.
 *
 * `query` is what the operator has typed (debounced) and `opened` whether the palette is open: a source
 * that searches fetches only while it is open, never on every keystroke of a broker (ADR-0109).
 */
export type PaletteSource = ComponentType<{
  clusterId?: string;
  query: string;
  opened: boolean;
  report: (groups: PaletteGroup[]) => void;
}>;

/** A group of the command palette. */
export type PaletteGroup = SpotlightActionGroupData & {
  /** About what the page shows: listed right after Recent before anything is typed, and found by its rows' own words. */
  here?: boolean;
  /** Offers that take whatever is typed, such as a search for it: listed after everything that was found. */
  fallback?: boolean;
};

/** Handles one frame of a stream topic the feature owns (ADR-0070). */
export type TopicHandler = (frame: {
  clusterId: string;
  /** The frame's payload, as the server sent it. */
  data: string;
  /** Invalidates a query key, or only marks it stale while refreshing is paused. */
  invalidate: (queryKey: readonly unknown[]) => void;
}) => void;

/** A page of every cluster whose kind a plugin adds: its entry in the navigation, and what it shows. */
export interface KindPageContribution extends NavContribution {
  View: ComponentType<{ clusterId: string }>;
}

/** What a frontend feature contributes to the shell (ADR-0070). */
export interface RahdarFeature {
  contract: typeof CONTRACT;
  /** A built-in's module id, or a plugin's id (a plugin is loaded from its own bundle at startup). */
  id: ModuleId;
  routes?: RouteContributions;
  nav?: NavContribution[];
  /**
   * The pages a cluster has when a plugin adds its kind, each at the address the same page has on a broker. The built-in
   * features give them, so that such a cluster is found and used like any other.
   */
  kindPages?: KindPageContribution[];
  /** Pages of the estate, listed in the sidebar outside any cluster (ADR-0235). */
  estateNav?: EstateNavContribution[];
  palette?: PaletteSource;
  slots?: SlotContributions;
  /**
   * A handler per stream topic the feature's backend module declares. A cluster's layout subscribes to
   * the topics of every enabled feature.
   */
  streamTopics?: Record<string, TopicHandler>;
  /**
   * A handler per stream topic, for pages outside any cluster. Frames come from every cluster the viewer may see;
   * `clusterId` names each one's, and `data` is the payload as a cluster stream's handler gets it. Only topics the
   * plugin's backend declares are carried. There is no replay: after a gap the stream invalidates every query whose
   * key starts with the plugin's id, so an estate query key starts with it.
   */
  estateStreamTopics?: Record<string, TopicHandler>;
}

export function defineFeature<T extends RahdarFeature>(feature: T): T {
  return feature;
}
