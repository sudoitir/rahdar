import { useMemo } from 'react';
import { Text } from '@mantine/core';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { EstateOverview } from './api.ts';
import { estateClusterColumns } from './clusterColumns.tsx';
import classes from './Overview.module.css';

/**
 * The clusters of the estate, a table for each system under its own heading: it reads the same with one cluster
 * and with twenty, its figures line up, and it stays monochrome while everything is healthy.
 */
export function ClusterTable({ overview, now }: Readonly<{ overview: EstateOverview; now: number }>) {
  const columns = useMemo(() => estateClusterColumns(now), [now]);
  return (
    <Section title="Clusters">
      <div className={classes.systems}>
        {overview.systems.map(({ system, clusters }) => (
          <Section key={system.id} title={system.name} headingLevel={3}>
            <DataTable
              variant="static"
              label={`${system.name} clusters`}
              storageKey={`estate.dashboard.${system.id}`}
              columns={columns}
              data={clusters}
              rowKey={(c) => c.id}
              empty={
                <EmptyState kind="empty" title="No clusters" description="No cluster of this system is visible." />
              }
            />
          </Section>
        ))}
      </div>
      {overview.clustersTruncated > 0 ? (
        <Text size="sm" c="dimmed">
          {overview.clustersTruncated} more {overview.clustersTruncated === 1 ? 'cluster is' : 'clusters are'} not
          listed. Open Clusters in the sidebar to see them all.
        </Text>
      ) : null}
    </Section>
  );
}
