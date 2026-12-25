import { useMemo, type ReactNode } from 'react';

import { NotRefreshed } from '../../kernel/api/NotRefreshed.tsx';
import { missingWords, useEstateClusters } from '../../kernel/clusters/estateClusters.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useEnvironments } from './api.ts';
import { clusterColumns } from './estateColumns.tsx';
import { NoClusters, RegisterCluster } from './EmptyEstate.tsx';

/**
 * The estate's Clusters page: every cluster of every connected system with comparable health, read the same way
 * for every system, and Register cluster as the page's one primary action (cluster-registration spec).
 */
export function ClustersPage() {
  const clusters = useEstateClusters();
  const environments = useEnvironments();
  const zone = useDisplayZone();
  const byId = useMemo(() => new Map((environments.data ?? []).map((e) => [e.id, e])), [environments.data]);
  const columns = useMemo(() => clusterColumns(byId, zone), [byId, zone]);

  let body: ReactNode;
  if (clusters.isPending) body = <LoadingState label="Loading clusters" blockSize="24rem" />;
  else if (!clusters.data) body = <ErrorState error={clusters.error} onRetry={() => void clusters.refetch()} />;
  else if (clusters.data.length === 0) body = <NoClusters action={<RegisterCluster />} />;
  else {
    const silent = clusters.data.filter((c) => c.place === 'broker' && c.health === 'UNKNOWN').map((c) => c.name);
    body = (
      <>
        {clusters.queries.map((query, at) => (
          <NotRefreshed key={at === 0 ? 'brokers' : 'plugins'} query={query} />
        ))}
        {clusters.missing ? (
          <Notice tone="warning" title="Some clusters are missing here">
            {missingWords(clusters.missing)} The rest are shown.
          </Notice>
        ) : null}
        {silent.length > 0 ? (
          <Notice tone="warning" title="Some clusters are not answering">
            Rahdar has no answer from the brokers of {silent.join(', ')}; {silent.length === 1 ? 'its' : 'their'} health
            is unknown until they answer. The rest are shown.
          </Notice>
        ) : null}
        <DataTable
          variant="static"
          label="Clusters"
          storageKey="estate.clusters"
          columns={columns}
          data={clusters.data}
          rowKey={(c) => c.id}
          toolbar={{ primary: <RegisterCluster /> }}
          empty={<EmptyState kind="empty" title="No clusters yet" description="Register a cluster to see it here." />}
        />
      </>
    );
  }

  return (
    <Page>
      <PageHeader title="Clusters" description="Every cluster you may read, with its health." />
      {body}
    </Page>
  );
}
