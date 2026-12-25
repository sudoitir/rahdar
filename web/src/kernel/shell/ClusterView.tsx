import { Outlet, useLocation } from '@tanstack/react-router';

import { useCan } from '../auth/useCan.ts';
import type { ClusterPlace } from '../clusters/pluginClusters.ts';
import type { NavContribution } from '../feature.ts';
import { useFeatures } from '../features.ts';
import { clusterSubPath, useCurrentView } from '../nav/currentView.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';

/**
 * The routed view of a cluster, or, at the address of one the operator may not read, what is missing: the same right the
 * sidebar marks as "No access". The server answers such a read with 404, which hides what the operator may not know of,
 * and a page that reads it as an empty list or a cluster that is gone would say something false.
 *
 * A cluster whose kind a plugin adds has the same addresses and other pages, so this is the one place that tells the two
 * apart: a broker's screen is never mounted for it.
 */
export function ClusterView({ clusterId, place }: Readonly<{ clusterId: string; place: ClusterPlace }>) {
  return place === 'plugin' ? <KindView clusterId={clusterId} /> : <BrokerView clusterId={clusterId} />;
}

function BrokerView({ clusterId }: Readonly<{ clusterId: string }>) {
  const view = useCurrentView();
  const { canAnywhere } = useCan();
  const item = view?.own ? view.item : undefined;
  if (!item?.permission || canAnywhere(item.permission, clusterId)) return <Outlet />;
  return <NoAccess item={item} />;
}

function KindView({ clusterId }: Readonly<{ clusterId: string }>) {
  const { pathname } = useLocation();
  const features = useFeatures();
  const { canAnywhere } = useCan();
  const path = clusterSubPath(pathname);
  const page = features.flatMap((feature) => feature.kindPages ?? []).find((candidate) => candidate.path === path);
  if (!page) {
    return (
      <Page>
        <PageHeader title="Not on this cluster" />
        <EmptyState
          kind="empty"
          title="This page is for message brokers"
          description="A plugin added this cluster. Its pages are in the sidebar."
        />
      </Page>
    );
  }
  if (page.permission && !canAnywhere(page.permission, clusterId)) return <NoAccess item={page} />;
  return <page.View key={clusterId} clusterId={clusterId} />;
}

function NoAccess({ item }: Readonly<{ item: NavContribution }>) {
  return (
    <Page>
      <PageHeader title={item.label} />
      <EmptyState
        kind="empty"
        title="No access"
        description={`Ask an administrator for the ${item.permission} permission on this cluster.`}
      />
    </Page>
  );
}
