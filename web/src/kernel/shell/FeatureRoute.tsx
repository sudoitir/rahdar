import { useRef, type ReactNode } from 'react';
import { useParams } from '@tanstack/react-router';

import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { FeatureRefusedNotice } from './FeatureRefusedNotice.tsx';
import { FeatureUnavailable } from './FeatureUnavailable.tsx';
import { supportedFeaturesLink, useClusterFeature } from './useClusterFeature.ts';
import { useClusterKinds } from './useClusterSystem.ts';
import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';

/** The height a view holds while the cluster loads, so the page does not jump when the view arrives. */
const VIEW_BLOCK_SIZE = '24rem';

/**
 * A view behind the cluster feature it needs (ADR-0258): the view when the cluster can do it, the page that says it
 * cannot, and why, when it cannot. It waits for the cluster, because a claim about what it can do is made only once it
 * is known.
 *
 * <p>Three things are said over a view that stays. A read the broker refuses the connection's account says so. A feature that stops being available while its page is open does not
 * replace the page under the operator: the page stays, with a notice that says why, and its controls go away. A read that
 * only some nodes report says which do not, for as long as they differ.
 */
export function FeatureRoute({ feature, children }: Readonly<{ feature: string; children: ReactNode }>) {
  const { clusterId } = useParams({ strict: false }) as { clusterId?: string };
  const status = useClusterFeature(clusterId, feature);
  const ledger = useClusterKinds(clusterId)?.features;
  // Whether this page has been offered, so that losing the feature later is told and not simply swapped in.
  const offered = useRef(false);
  if (status.visible) offered.current = true;

  if (!status.known) return <LoadingState label="Loading the page" blockSize={VIEW_BLOCK_SIZE} />;
  if (!clusterId || !status.entry) return <>{children}</>;
  if (!status.visible) {
    if (!offered.current) {
      return <FeatureUnavailable clusterId={clusterId} entry={status.entry} redacted={ledger?.redacted ?? false} />;
    }
    return (
      <>
        <Notice
          tone="warning"
          title={`Rahdar can no longer use ${status.entry.label} on this cluster`}
          action={
            <Anchor component={Link} to={supportedFeaturesLink(clusterId, feature)} size="sm">
              See Supported features
            </Anchor>
          }
        >
          {status.entry.reason} What is on screen may be out of date.
        </Notice>
        {children}
      </>
    );
  }
  const behind = status.entry.nodes.filter((n) => !n.supported && !n.unknown);
  return (
    <>
      <FeatureRefusedNotice status={status} />
      {status.entry.state === 'AVAILABLE' && behind.length > 0 ? (
        <Notice
          tone="info"
          title="Some nodes do not report this"
          action={
            <Anchor component={Link} to={supportedFeaturesLink(clusterId, feature)} size="sm">
              See Supported features
            </Anchor>
          }
        >
          {status.entry.reason}
        </Notice>
      ) : null}
      {children}
    </>
  );
}
