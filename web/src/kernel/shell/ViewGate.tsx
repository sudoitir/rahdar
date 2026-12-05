import type { ReactNode } from 'react';
import { useParams } from '@tanstack/react-router';

import { LoadingState } from '../../ui/LoadingState.tsx';
import { RouteNotFound } from './RouteNotFound.tsx';
import { useClusterKinds } from './useClusterSystem.ts';

/** The height a view holds while the cluster loads, so the page does not jump when the view arrives. */
const VIEW_BLOCK_SIZE = '24rem';

/**
 * A view the cluster's system declares (ADR-0244), or the not-found page on a cluster whose system does not. It waits
 * for the cluster, because a claim about its views is made only once they are known.
 */
export function ViewGate({ view, children }: Readonly<{ view: string; children: ReactNode }>) {
  const { clusterId } = useParams({ strict: false }) as { clusterId?: string };
  const cluster = useClusterKinds(clusterId);
  if (cluster === undefined) return <LoadingState label="Loading the page" blockSize={VIEW_BLOCK_SIZE} />;
  return cluster.views.includes(view) ? <>{children}</> : <RouteNotFound />;
}
