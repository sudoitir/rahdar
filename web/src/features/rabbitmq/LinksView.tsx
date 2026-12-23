import { useMemo } from 'react';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { Button, Stack, Text } from '@mantine/core';
import { useParams, useSearch } from '@tanstack/react-router';

import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import type { ActionVerb } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { gapsOf } from '../../kernel/api/paging.ts';
import { ClusterListGaps, ShortListEmpty } from '../clusters/index.ts';
import { op, useChange, useFederationLinks, useShovels, type FederationLink, type Shovel } from './api.ts';
import { ChangeDialog } from './ChangeDialog.tsx';
import { useWriteGate } from './gate.ts';
import { FilterBar } from './FilterBar.tsx';
import type { FilterSearch } from './search.ts';
import { STATIC_SHOVEL_REASON } from './words.ts';

const DELETE: ActionVerb = { verb: 'Delete', past: 'Deleted', progressive: 'Deleting' };

/** A shovel the node's configuration defines cannot be deleted through the API. */
const isStatic = (s: Shovel) => s.managedBy === 'configuration';

function shovelColumns(gate: GateVerdict, onDelete: (s: Shovel) => void): Column<Shovel>[] {
  return [
    { id: 'vhost', header: 'Virtual host', accessor: (s) => s.vhost, kind: 'identifier', priority: 'high' },
    { id: 'name', header: 'Shovel', accessor: (s) => s.name, kind: 'identifier', priority: 'essential' },
    { id: 'state', header: 'State', accessor: (s) => s.state ?? 'Unknown', kind: 'status', priority: 'essential' },
    { id: 'source', header: 'Reads from', accessor: (s) => s.source, kind: 'code', priority: 'high' },
    { id: 'destination', header: 'Writes to', accessor: (s) => s.destination, kind: 'code', priority: 'high' },
    {
      id: 'delete',
      header: 'Change',
      accessor: (s) => (isStatic(s) ? 'Defined in configuration' : 'Delete'),
      cell: (s) =>
        isStatic(s) ? (
          <Text size="xs" c="dimmed">
            {STATIC_SHOVEL_REASON}
          </Text>
        ) : (
          <PermissionGate verdict={gate} what="deleting a shovel">
            <Button
              size="compact-xs"
              variant="subtle"
              disabled={gate.kind === 'blocked'}
              aria-label={`Delete shovel ${s.name}`}
              onClick={() => onDelete(s)}
            >
              Delete
            </Button>
          </PermissionGate>
        ),
      kind: 'text',
      wrap: true,
      priority: 'essential',
    },
  ];
}

const LINK_COLUMNS: Column<FederationLink>[] = [
  { id: 'vhost', header: 'Virtual host', accessor: (l) => l.vhost, kind: 'identifier', priority: 'high' },
  { id: 'name', header: 'Federated', accessor: (l) => l.name, kind: 'identifier', priority: 'essential' },
  { id: 'type', header: 'Type', accessor: (l) => l.type, kind: 'status', priority: 'high' },
  { id: 'upstream', header: 'Upstream', accessor: (l) => l.upstream, kind: 'identifier', priority: 'essential' },
  { id: 'status', header: 'Status', accessor: (l) => l.status ?? 'Unknown', kind: 'status', priority: 'essential' },
  { id: 'source', header: 'Reads from', accessor: (l) => l.source, kind: 'code', priority: 'low' },
];

type ShovelsQuery = ReturnType<typeof useShovels>;
type LinksQuery = ReturnType<typeof useFederationLinks>;

/** The shovels table, or what to enable when their plugin is missing. */
function ShovelsSection({ shovels, columns }: Readonly<{ shovels: ShovelsQuery; columns: Column<Shovel>[] }>) {
  const rows = shovels.data?.pages.flatMap((p) => p.data) ?? [];
  const gaps = gapsOf(shovels.data?.pages);
  return (
    <Section title="Shovels">
      <Stack gap="sm">
        <DataTable
          variant="static"
          label="Shovels"
          storageKey="rabbitmq.shovels"
          columns={columns}
          data={rows}
          rowKey={(s) => s.id}
          height={{ maxRows: 12 }}
          loading={shovels.isPending}
          error={
            shovels.isError ? <ErrorState error={shovels.error} onRetry={() => void shovels.refetch()} /> : undefined
          }
          empty={
            gaps.length > 0 ? (
              <ShortListEmpty gaps={gaps} nouns="shovels" />
            ) : (
              <EmptyState
                kind="empty"
                title="No shovels"
                description="A shovel reads messages from one queue or exchange and writes them to another."
              />
            )
          }
        />
        {shovels.hasNextPage ? (
          <Button size="xs" variant="default" onClick={() => void shovels.fetchNextPage()}>
            Load more shovels
          </Button>
        ) : null}
      </Stack>
    </Section>
  );
}

/** The body of the federation section: the remedy, the loading frame, or the table. */
function FederationBody({ links }: Readonly<{ links: LinksQuery }>) {
  const rows = links.data?.pages.flatMap((p) => p.data) ?? [];
  const gaps = gapsOf(links.data?.pages);
  if (links.isPending) return <LoadingState label="Loading the federation links" blockSize="6rem" />;
  return (
    <DataTable
      variant="static"
      label="Federation links"
      storageKey="rabbitmq.federation"
      columns={LINK_COLUMNS}
      data={rows}
      rowKey={(l) => `${l.vhost}/${l.type}/${l.name}/${l.upstream}`}
      height={{ maxRows: 12 }}
      error={links.isError ? <ErrorState error={links.error} onRetry={() => void links.refetch()} /> : undefined}
      empty={
        gaps.length > 0 ? (
          <ShortListEmpty gaps={gaps} nouns="federation links" />
        ) : (
          <EmptyState
            kind="empty"
            title="No federation links"
            description="A federated exchange or queue reads from an upstream broker."
          />
        )
      }
    />
  );
}

/**
 * The shovels and federation links of a RabbitMQ cluster. Each lives in a plugin; when it is not enabled the
 * section says what to enable. A shovel the node's configuration defines is listed and cannot be deleted here.
 */
export function LinksView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as FilterSearch;
  const shovels = useShovels(clusterId, search);
  const links = useFederationLinks(clusterId, search);
  const gate = useWriteGate(clusterId, 'route:write', 'Change shovels');
  // Each lives in a broker plugin; a section whose plugin is not enabled is not shown, and Supported features says
  // what to enable.
  const shovelsOffered = useClusterFeature(clusterId, FEATURE.rabbitmqShovels).visible;
  const federationOffered = useClusterFeature(clusterId, FEATURE.rabbitmqFederation).visible;
  const remove = useChange<Shovel>(clusterId, (s) => op(clusterId, 'DELETE', `shovels/${encodeURIComponent(s.id)}`));
  const { start: startRemove } = remove;
  const cols = useMemo(() => shovelColumns(gate, startRemove), [gate, startRemove]);
  const doomed = remove.reviewed?.vars;
  // Both lists are short for the same virtual hosts, so the page says it once, when both have answered.
  const waiting = (shovelsOffered && shovels.isPending) || (federationOffered && links.isPending);
  const pages = waiting
    ? []
    : [...((shovelsOffered && shovels.data?.pages) || []), ...((federationOffered && links.data?.pages) || [])];

  return (
    <Page>
      <PageHeader
        title="Shovels and federation"
        description="The links that move messages between brokers and between virtual hosts."
      />
      <FilterBar label="Link filters" fields={[{ name: 'vhost', label: 'Virtual host' }]} />
      <ClusterListGaps
        clusterId={clusterId}
        gaps={gapsOf(pages)}
        empty={pages.length > 0 && pages.every((p) => p.data.length === 0)}
      />
      {shovelsOffered ? <ShovelsSection shovels={shovels} columns={cols} /> : null}
      {/* Below the shovels, shown once they have settled: its own loading rows would otherwise move when the shovels above shrink. */}
      {federationOffered && (!shovelsOffered || !shovels.isPending) ? (
        <Section title="Federation links">
          <FederationBody links={links} />
        </Section>
      ) : null}
      <ChangeDialog
        change={remove}
        title="Delete a shovel"
        action={DELETE}
        confirmLabel="Delete 1 shovel"
        destructive
        subject={doomed ? `shovel "${doomed.name}"` : 'the shovel'}
      />
    </Page>
  );
}
