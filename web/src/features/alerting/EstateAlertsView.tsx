import { useMemo } from 'react';
import { Select, Tabs } from '@mantine/core';
import { useNavigate, useSearch } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Pager } from '../../ui/Pager.tsx';
import { TabsRow } from '../../ui/TabsRow.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useClusters } from '../clusters/index.ts';
import { useFiringAcross, type AlertFiringView } from './api.ts';
import type { ApiError } from '../../kernel/api/request.ts';
import { estateFiringColumns } from './columns.ts';
import { estateAlertsSearch, type EstateAlertsSearch } from './estateAlertsSearch.ts';
import classes from './EstateAlerts.module.css';
import { WeekPanel } from './WeekPanel.tsx';

const PAGE_SIZE = 50;

const rowKey = (f: AlertFiringView) => String(f.seq);

/**
 * Why the firings could not be listed. A refusal for the cluster the filter names (a shared link, a grant taken
 * away) closes only that cluster, so it says so and offers the way back to the rest; anything else is an error.
 */
function FiringError({
  error,
  refusedOn,
  onClearFilter,
  onRetry,
}: Readonly<{ error: ApiError; refusedOn?: string; onClearFilter: () => void; onRetry: () => void }>) {
  if (refusedOn === undefined) return <ErrorState error={error} onRetry={onRetry} />;
  return (
    <EmptyState
      kind="filtered"
      title={`You may not read alerts on ${refusedOn}`}
      description="Reading a cluster's alerts needs the alert:read permission on it. Clear the filter to see the clusters whose alerts you may read."
      onClearFilters={onClearFilter}
    />
  );
}

/** Nothing fires: on the one cluster the filter names, or on every cluster the viewer may read alerts on. */
function NothingFiring({
  on,
  readable,
  onClearFilter,
}: Readonly<{ on?: string; readable: number; onClearFilter: () => void }>) {
  if (on !== undefined) {
    return (
      <EmptyState
        kind="filtered"
        title={`Nothing is firing on ${on}`}
        description="Other clusters may still have alerts firing; this filter shows one cluster."
        onClearFilters={onClearFilter}
      />
    );
  }
  const where = readable === 1 ? 'the cluster' : `the ${readable} clusters`;
  return (
    <EmptyState
      kind="empty"
      title="Nothing is firing"
      description={`Every enabled rule is OK on ${where} you may read. Rules are on each cluster’s Alerts.`}
    />
  );
}

/**
 * The estate's Alerts page (alerting spec, ADR-0235): what is firing now on every cluster the viewer may read
 * alerts on, filtered as each cluster's own list is, and the installation's own firings for a viewer who may read
 * them, newest first. Read-only: rules and history stay on each cluster's Alerts. The cluster filter and the page
 * are in the address.
 */
export function EstateAlertsView() {
  const search = estateAlertsSearch(useSearch({ strict: false }));
  const navigate = useNavigate();
  const page = search.page ?? 1;
  const zone = useDisplayZone();
  const clusters = useClusters();
  const firing = useFiringAcross(search.cluster, page, PAGE_SIZE);
  const { reach } = useCan();
  // Only the clusters whose alerts the viewer may read are offered and counted: a filter to another would claim
  // something about it the viewer has no right to be told. Until the answer arrives, a cluster is offered.
  const alerting = (clusters.data ?? []).filter((c) => reach('alert:read', c.id) !== 'none');
  const names = useMemo(() => new Map((clusters.data ?? []).map((c) => [c.id, c.name])), [clusters.data]);
  const columns = useMemo(() => estateFiringColumns(zone, names), [zone, names]);

  const write = (patch: EstateAlertsSearch) =>
    void navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({ ...prev, page: undefined, ...patch }),
    });

  // A cluster named in the address that the viewer may not read alerts on is refused as not found, as on its own screen.
  const refused =
    firing.isError && (firing.error.status === 403 || (firing.error.status === 404 && Boolean(search.cluster)));
  // Refused with no filter: the viewer reads alerts nowhere. Refused for a named cluster (a shared link, a grant
  // taken away): only that cluster is closed to them, and the filter is how they get back to the rest.
  const forbidden = refused && !search.cluster;

  return (
    <Page fill>
      <PageHeader title="Alerts" description="On every cluster you may read alerts on." />
      {forbidden ? (
        <ErrorState
          error={firing.error}
          next="Reading alerts needs the alert:read permission, on Rahdar or on a cluster. Ask an administrator to grant it."
        />
      ) : (
        <Tabs
          className={classes.tabs}
          value={search.view ?? 'firing'}
          onChange={(view) => write({ view: view === 'week' ? 'week' : undefined, cluster: undefined })}
        >
          <TabsRow label="Alerts">
            <Tabs.Tab value="firing">Firing</Tabs.Tab>
            <Tabs.Tab value="week">This week</Tabs.Tab>
          </TabsRow>
          <Tabs.Panel value="week" className={classes.panel} keepMounted={false}>
            <WeekPanel names={names} />
          </Tabs.Panel>
          <Tabs.Panel value="firing" className={classes.panel} keepMounted={false}>
            <Toolbar
              label="Alert filters"
              start={
                <Select
                  label="Cluster"
                  data={alerting.map((c) => ({ value: c.id, label: c.name }))}
                  value={search.cluster ?? null}
                  onChange={(cluster) => write({ cluster: cluster ?? undefined })}
                  placeholder="All clusters"
                  clearable
                  w="14rem"
                />
              }
            />
            <DataTable
              label="Firing alerts"
              storageKey="alerting.estate"
              height="fill"
              columns={columns}
              data={firing.data?.data ?? []}
              rowKey={rowKey}
              paged={(firing.data?.count ?? 0) > (firing.data?.data.length ?? 0)}
              cellFilters={{
                cluster: ({ clusterId }) => {
                  const label = names.get(clusterId ?? '');
                  return clusterId && label && clusterId !== search.cluster
                    ? { label, apply: () => write({ cluster: clusterId }) }
                    : undefined;
                },
              }}
              loading={firing.isPending}
              error={
                firing.isError ? (
                  <FiringError
                    error={firing.error}
                    refusedOn={refused ? (names.get(search.cluster ?? '') ?? 'this cluster') : undefined}
                    onClearFilter={() => write({ cluster: undefined })}
                    onRetry={() => void firing.refetch()}
                  />
                ) : undefined
              }
              toolbar={{
                end: firing.data ? (
                  <Pager
                    page={page}
                    pageSize={PAGE_SIZE}
                    total={firing.data.count ?? 0}
                    onChange={(next) =>
                      void navigate({
                        to: '.',
                        search: (prev: Record<string, unknown>) => ({ ...prev, page: next > 1 ? next : undefined }),
                      })
                    }
                    label="firing alerts"
                  />
                ) : undefined,
              }}
              empty={
                <NothingFiring
                  on={search.cluster ? (names.get(search.cluster) ?? 'this cluster') : undefined}
                  readable={alerting.length}
                  onClearFilter={() => write({ cluster: undefined })}
                />
              }
            />
          </Tabs.Panel>
        </Tabs>
      )}
    </Page>
  );
}
