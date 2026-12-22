import { useMemo } from 'react';

import type { GateVerdict } from '../../ui/permissionGate.ts';
import type { components } from '../api/schema.d.ts';
import { useClusterKinds } from './useClusterSystem.ts';

export type ClusterFeatures = components['schemas']['ClusterFeaturesView'];
export type FeatureEntry = components['schemas']['FeatureEntryView'];
export type FeatureState = FeatureEntry['state'];

/** What the cluster's ledger says of one feature, in the terms a screen decides by (ADR-0258). */
export interface FeatureStatus {
  /** The cluster's ledger has arrived. Until it has, nothing is claimed about what the cluster can do. */
  known: boolean;
  /**
   * Offer the feature: it is available, not yet established, or refused to the account. Never true before the ledger
   * arrives.
   */
  visible: boolean;
  /** Not yet established: offer it enabled, and say that the first attempt settles it. */
  uncertain: boolean;
  /**
   * The broker refuses it to the account the connection uses: a control stays visible, disabled with this reason. A page
   * that reads stays reachable and says it.
   */
  refusal?: Extract<GateVerdict, { kind: 'blocked' }>;
  /** The ledger's entry, when the feature is one a module declared. */
  entry?: FeatureEntry;
}

/**
 * Whether a feature is offered on a cluster. A feature the cluster cannot do, or that cannot exist on its system, is
 * not offered; unknown is, and so is one the broker refuses the account, with its refusal. A feature the ledger does not
 * list makes no claim, so it is offered. With the cluster's id, a refusal leads to the feature in Supported features.
 */
export function featureStatus(
  features: ClusterFeatures | undefined,
  id: string | undefined,
  clusterId?: string,
): FeatureStatus {
  if (!features) return { known: false, visible: false, uncertain: false };
  if (id === undefined) return { known: true, visible: true, uncertain: false };
  const entry = features.entries.find((e) => e.id === id);
  if (!entry) return { known: true, visible: true, uncertain: false };
  return {
    known: true,
    visible: entry.state !== 'UNAVAILABLE' && entry.state !== 'NOT_APPLICABLE',
    uncertain: entry.state === 'UNKNOWN',
    refusal:
      entry.state === 'REFUSED'
        ? {
            kind: 'blocked',
            reason: entry.reason,
            link: clusterId ? { label: 'See what to grant', to: supportedFeaturesLink(clusterId, id) } : undefined,
          }
        : undefined,
    entry,
  };
}

/** One feature of one cluster, read from the cluster the clusters feature already keeps fresh. */
export function useClusterFeature(clusterId: string | undefined, id: string | undefined): FeatureStatus {
  const features = useClusterKinds(clusterId)?.features;
  return useMemo(() => featureStatus(features, id, clusterId), [features, id, clusterId]);
}

/** Where a feature is listed with its reason and remedy: the cluster's Supported features. */
export function supportedFeaturesLink(clusterId: string, featureId?: string): string {
  const feature = featureId ? `&feature=${encodeURIComponent(featureId)}` : '';
  return `/clusters/${clusterId}/settings?tab=supported-features${feature}`;
}
