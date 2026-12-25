import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';

import { branding } from '../../branding.ts';
import type { ApiError } from '../api/request.ts';
import { unreadable } from '../api/unreadable.ts';
import {
  brokerClustersOptions,
  pluginClustersOptions,
  type ClusterPlace,
  type ClusterSummary,
  type PluginClusterSummary,
} from './pluginClusters.ts';

/** How a cluster is, on the one scale every kind of cluster is compared on. */
export type EstateHealth = 'OK' | 'DEGRADED' | 'CRITICAL' | 'UNREACHABLE' | 'UNKNOWN';

/** A cluster of the estate, whoever looks after it. */
export interface EstateCluster {
  id: string;
  name: string;
  place: ClusterPlace;
  /** What it is, such as "Apache Kafka" or the name a plugin gives its kind. */
  system: string;
  environmentId: string | null;
  health: EstateHealth;
  /** The health in words. */
  healthWord: string;
  /** Why it is not healthy, when that is known. */
  cause: string | null;
  /** How many nodes it has; null for a kind that has none. */
  nodeCount: number | null;
  /** Some node does not answer, whatever level the cluster is at. */
  silent: boolean;
  updatedAt: string;
  /** A broker's feature states, by id. */
  features?: ClusterSummary['features'];
}

/** What keeps a plugin from looking after its clusters, in the words of a badge and of a sentence. */
export const PLUGIN_STATE: Record<PluginClusterSummary['pluginState'], { word: string; reason: string }> = {
  RUNNING: { word: 'Running', reason: '' },
  STARTING: { word: 'Plugin is starting', reason: 'Its plugin is starting.' },
  DISABLED: { word: 'Plugin is off', reason: 'Its plugin is turned off.' },
  FAILED: { word: 'Plugin failed', reason: 'Its plugin did not start.' },
  MISSING: { word: 'Plugin is not installed', reason: 'Its plugin is not installed.' },
  TOO_OLD: { word: 'Plugin is too old', reason: 'A newer version of its plugin saved it.' },
};

const PLUGIN_HEALTH: Record<Exclude<EstateHealth, 'UNKNOWN'>, string> = {
  OK: 'Healthy',
  DEGRADED: 'Degraded',
  CRITICAL: 'Critical',
  UNREACHABLE: 'Not answering',
};

const BROKER_HEALTH: Record<ClusterSummary['health'], string> = {
  OK: 'Healthy',
  DEGRADED: 'Degraded',
  CRITICAL: 'Critical',
  UNKNOWN: 'Not answering',
};

export function brokerCluster(cluster: ClusterSummary): EstateCluster {
  return {
    id: cluster.id,
    name: cluster.name,
    place: 'broker',
    system: cluster.system.name,
    environmentId: cluster.environmentId ?? null,
    health: cluster.health,
    healthWord: BROKER_HEALTH[cluster.health],
    cause: null,
    nodeCount: cluster.nodeCount,
    silent: cluster.reachability === 'PARTIAL',
    updatedAt: cluster.updatedAt,
    features: cluster.features,
  };
}

/** The last health a plugin saw is not today's once the plugin has stopped looking. */
export function pluginCluster(cluster: PluginClusterSummary): EstateCluster {
  const watched = cluster.pluginState === 'RUNNING';
  const health = watched ? (cluster.health ?? 'UNKNOWN') : 'UNKNOWN';
  let healthWord = PLUGIN_STATE[cluster.pluginState].word;
  if (watched) healthWord = health === 'UNKNOWN' ? 'Not checked yet' : PLUGIN_HEALTH[health];
  return {
    id: cluster.id,
    name: cluster.name,
    place: 'plugin',
    system: cluster.kindLabel,
    environmentId: cluster.environmentId ?? null,
    health,
    healthWord,
    cause: watched ? (cluster.cause ?? null) : PLUGIN_STATE[cluster.pluginState].reason,
    nodeCount: null,
    silent: false,
    updatedAt: cluster.updatedAt,
  };
}

/** Which clusters a failed list leaves out, for a notice. */
export const missingWords = (place: ClusterPlace) =>
  place === 'broker'
    ? `${branding.productShortName} could not read the message brokers.`
    : `${branding.productShortName} could not read the clusters that plugins add.`;

/**
 * Every cluster the viewer may read, the brokers' and the plugins', in one list. When one of the two lists cannot be read the
 * other is still given, and `missing` says which is left out. It is an error only when nothing is left to show: an
 * estate that looks empty because a read failed would be a false statement.
 */
export function useEstateClusters() {
  const brokers = useQuery({ ...brokerClustersOptions, refetchInterval: 5_000 });
  const plugins = useQuery({ ...pluginClustersOptions, refetchInterval: 5_000 });
  const noBrokers = unreadable(brokers);
  const noPlugins = unreadable(plugins);
  const brokerList = noBrokers ? undefined : brokers.data;
  const pluginList = noPlugins ? undefined : plugins.data;
  const isPending = (!noBrokers && brokerList === undefined) || (!noPlugins && pluginList === undefined);

  const all = useMemo(
    () => [...(brokerList ?? []).map(brokerCluster), ...(pluginList ?? []).map(pluginCluster)],
    [brokerList, pluginList],
  );
  const failed = (noBrokers || noPlugins) && all.length === 0 && !isPending;
  let missing: ClusterPlace | null = null;
  if (!failed && !isPending && (noBrokers || noPlugins)) missing = noBrokers ? 'broker' : 'plugin';
  const error: ApiError | null = brokers.error ?? plugins.error;

  return {
    data: isPending || failed ? undefined : all,
    isPending,
    /** The first read is under way: one that waits for a connection is not. */
    isLoading: brokers.isLoading || plugins.isLoading,
    isError: failed,
    error,
    missing,
    /** Each list as it was read, for the line that says it is not current. */
    queries: [brokers, plugins] as const,
    refetch: () => Promise.all([brokers.refetch(), plugins.refetch()]),
  };
}
