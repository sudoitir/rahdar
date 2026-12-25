import { Suspense, useMemo, useState } from 'react';
import { useParams } from '@tanstack/react-router';

import { ActionHostProvider } from '../actions/ActionHost.tsx';
import { useClusterPlace } from '../clusters/pluginClusters.ts';
import { useFeatures } from '../features.ts';
import { useSlot } from '../slots.ts';
import { useClusterStream } from '../stream/useClusterStream.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { PageStatus } from '../../ui/PageTrail.ts';
import { ClusterView } from './ClusterView.tsx';
import styles from './ClusterLayout.module.css';

/**
 * One cluster's screen: the notices that need a row of their own, then the routed view, whose own `PageHeader` is
 * the page's one h1 and draws the breadcrumb above it (ADR-0163, amended by ADR-0251). Where the operator is, and
 * the cluster's name, nodes and health, are the header's context switcher (ADR-0270), so nothing here repeats them.
 * Each `cluster.header` contribution takes a full row and renders nothing when it has nothing to say.
 *
 * The contributions and the view sit in one `Suspense`: the cluster is read before anything of the column paints, so
 * the notices and the view arrive in one commit and entering a cluster moves nothing. The fallback shows after
 * 150 ms only (`LoadingState`), so a cached or quick load shows nothing.
 *
 * It hosts the dialogs row actions open (ADR-0107), and mounts the cluster's one SSE stream, subscribed
 * to the topics of every enabled feature (ADR-0018, ADR-0070). A view never opens a second one for a
 * topic a feature handles: a second `EventSource` is a second connection. The stream reconnects
 * indefinitely and reports its state to the header's freshness mark (ADR-0052); while it is down
 * the per-hook refetch intervals keep every view updating.
 */
export function ClusterLayout() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const topics = [...new Set(useFeatures().flatMap((feature) => Object.keys(feature.streamTopics ?? {})))].sort(
    (a, b) => a.localeCompare(b),
  );
  const place = useClusterPlace(clusterId);
  // The topics are a broker's, and so are the notices above its views.
  useClusterStream(clusterId, place === 'broker' ? topics : []);
  const notices = useSlot('cluster.header');
  const header = place === 'broker' ? notices : [];
  const [host, setHost] = useState<HTMLElement | null>(null);
  const status = useMemo(() => ({ host, setHost }), [host]);

  // The action host is per cluster: the dialogs row actions open live here, outside every grid, and
  // leaving the cluster closes them.
  return (
    <ActionHostProvider>
      <div className={styles.layout}>
        <PageStatus value={status}>
          <Suspense fallback={<LoadingState label="Loading the cluster" blockSize="100%" />}>
            <div className={styles.context}>
              {header.map(({ id, Component }) => (
                <Component key={id} clusterId={clusterId} />
              ))}
            </div>
            {place ? (
              <ClusterView clusterId={clusterId} place={place} />
            ) : (
              <LoadingState label="Loading the cluster" blockSize="100%" />
            )}
          </Suspense>
        </PageStatus>
      </div>
    </ActionHostProvider>
  );
}
