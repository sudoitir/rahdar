import { useMemo } from 'react';
import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';
import { DataTable, EmptyState, ErrorState, Page, PageHeader, pluginPath, type Column } from '@rahdar/plugin-sdk';

import { ID, useClusterNotes, type ClusterNotes } from './api.ts';

/**
 * The plugin's estate page, outside any cluster: how many notes each cluster holds. The server lists only the
 * clusters the viewer holds acme-notes:count on, so the page never filters them itself.
 */
export function NotesEstateView() {
  const clusters = useClusterNotes();

  const columns = useMemo<Column<ClusterNotes>[]>(
    () => [
      {
        id: 'cluster',
        header: 'Cluster',
        accessor: (c) => c.name,
        kind: 'identifier',
        priority: 'essential',
        cell: (c) => (
          <Anchor component={Link} to={`/clusters/${c.clusterId}/${pluginPath(ID)}`}>
            {c.name}
          </Anchor>
        ),
      },
      {
        id: 'notes',
        header: 'Notes',
        accessor: (c) => c.notes,
        kind: 'number',
        priority: 'essential',
      },
    ],
    [],
  );

  return (
    <Page fill>
      <PageHeader
        title="Notes across clusters"
        description="How many notes operators left on each cluster you may count them on. Open a cluster to read them."
      />
      <DataTable
        variant="static"
        label="Notes per cluster"
        columns={columns}
        data={clusters.data ?? []}
        rowKey={(c) => c.clusterId}
        loading={clusters.isPending}
        empty={
          <EmptyState
            kind="empty"
            title="No cluster to count notes on"
            description="You hold acme-notes:count on no cluster. An administrator grants it with a role on a cluster or an environment."
          />
        }
        error={
          clusters.isError ? <ErrorState error={clusters.error} onRetry={() => void clusters.refetch()} /> : undefined
        }
      />
    </Page>
  );
}
