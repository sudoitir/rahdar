import { Outlet } from '@tanstack/react-router';

import { useCan } from '../auth/useCan.ts';
import { useCurrentView } from '../nav/currentView.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';

/**
 * The routed view of a cluster, or, at the address of one the operator may not read, what is missing: the same right the
 * sidebar marks as "No access". The server answers such a read with 404, which hides what the operator may not know of,
 * and a page that reads it as an empty list or a cluster that is gone would say something false.
 */
export function ClusterView({ clusterId }: Readonly<{ clusterId: string }>) {
  const view = useCurrentView();
  const { canAnywhere } = useCan();
  const item = view?.own ? view.item : undefined;
  if (!item?.permission || canAnywhere(item.permission, clusterId)) return <Outlet />;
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
