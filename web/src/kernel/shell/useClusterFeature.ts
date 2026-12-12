import type { components } from '../api/schema.d.ts';
import { useClusterKinds } from './useClusterSystem.ts';

export type ClusterFeatures = components['schemas']['ClusterFeaturesView'];
export type FeatureEntry = components['schemas']['FeatureEntryView'];
export type FeatureState = FeatureEntry['state'];

/** What the cluster's ledger says of one feature, in the terms a screen decides by (ADR-0258). */
export interface FeatureStatus {
  /** The cluster's ledger has arrived. Until it has, nothing is claimed about what the cluster can do. */
  known: boolean;
  /** Offer the feature: it is available, or not yet established. Never true before the ledger arrives. */
  visible: boolean;
  /** Not yet established: offer it enabled, and say that the first attempt settles it. */
  uncertain: boolean;
  /** The ledger's entry, when the feature is one a module declared. */
  entry?: FeatureEntry;
}

/**
 * Whether a feature is offered on a cluster. A feature the cluster cannot do, or that cannot exist on its system, is
 * not offered; unknown is. A feature the ledger does not list makes no claim, so it is offered.
 */
export function featureStatus(features: ClusterFeatures | undefined, id: string | undefined): FeatureStatus {
  if (!features) return { known: false, visible: false, uncertain: false };
  if (id === undefined) return { known: true, visible: true, uncertain: false };
  const entry = features.entries.find((e) => e.id === id);
  if (!entry) return { known: true, visible: true, uncertain: false };
  return {
    known: true,
    visible: entry.state === 'AVAILABLE' || entry.state === 'UNKNOWN',
    uncertain: entry.state === 'UNKNOWN',
    entry,
  };
}

/** One feature of one cluster, read from the cluster the clusters feature already keeps fresh. */
export function useClusterFeature(clusterId: string | undefined, id: string | undefined): FeatureStatus {
  return featureStatus(useClusterKinds(clusterId)?.features, id);
}

/** Where a feature is listed with its reason and remedy: the cluster's Supported features. */
export function supportedFeaturesLink(clusterId: string, featureId?: string): string {
  const feature = featureId ? `&feature=${encodeURIComponent(featureId)}` : '';
  return `/clusters/${clusterId}/settings?tab=supported-features${feature}`;
}
