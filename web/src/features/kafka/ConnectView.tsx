import { useMemo, useState } from 'react';
import { Group, Button, Select, TextInput } from '@mantine/core';
import { useDebouncedCallback } from '@mantine/hooks';
import { Link, useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { featureGate } from '../../kernel/auth/featureGate.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { whenWords } from '../../kernel/time/whenWords.ts';
import { ConnectConfigDialog } from './ConnectConfigDialog.tsx';
import { ConnectReview } from './ConnectReview.tsx';
import { connectorColumns } from './connectColumns.tsx';
import { stateWord } from './connectWords.ts';
import { CONNECTOR_STATES, useConnectors, type ConnectorOp } from './connectApi.ts';
import type { ConnectSearch } from './search.ts';

/** When the Connect cluster last answered, or that it never has: never a blank. */
function lastSeenWords(lastSeenAt: string | null | undefined): string {
  const when = whenWords(lastSeenAt);
  return when ? `It last answered on ${when}.` : 'Rahdar has not had an answer from it yet.';
}

/** A reason as a sentence: the worker's own words may stop without a full stop, and the next sentence follows. */
function sentence(text: string): string {
  const trimmed = text.trim();
  return /[.!?]$/.test(trimmed) ? trimmed : `${trimmed}.`;
}

function connectorsEmpty(filtered: boolean, onClear: () => void) {
  if (filtered) {
    return (
      <EmptyState
        kind="filtered"
        title="No connector matches this filter"
        description="Connectors may still exist; none of them match the filter."
        onClearFilters={onClear}
      />
    );
  }
  return (
    <EmptyState
      kind="empty"
      title="No connectors"
      description="A connector moves data between Kafka topics and another system, with tasks that do the work. The Connect cluster has none yet."
    />
  );
}

/**
 * The connectors of a Kafka Connect cluster, failed ones first, each with its state and what went wrong in words. A
 * Connect cluster that does not answer is said to be unreachable, with the reason and when it last answered, rather
 * than shown as having no connectors.
 */
export function ConnectView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as ConnectSearch;
  const navigate = useNavigate();
  const connectors = useConnectors(clusterId, search);
  const { can, loading } = useCan();
  const manage = useClusterFeature(clusterId, FEATURE.kafkaConnectorsManage);
  const gate = featureGate(manage, can('connector:write', clusterId), 'Change Kafka Connect connectors', { loading });
  const [q, setQ] = useState(search.q ?? '');
  const [creating, setCreating] = useState(false);
  const [op, setOp] = useState<ConnectorOp | null>(null);

  const write = (patch: ConnectSearch) =>
    void navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }) });
  const writeQ = useDebouncedCallback((v: string) => write({ q: v || undefined }), 250);

  const columns = useMemo(() => connectorColumns(clusterId), [clusterId]);
  const data = connectors.data;
  const filtered = Boolean(search.state || search.q);
  const unreachable = data !== undefined && !data.reachable;
  const createGate: GateVerdict | null =
    gate && unreachable
      ? {
          kind: 'blocked',
          reason: 'The Connect cluster is not reachable, so a connector cannot be created now. Its reason is above.',
        }
      : gate;

  return (
    <Page fill>
      <PageHeader
        title="Kafka Connect"
        description="The Kafka Connect connectors of this cluster, failed ones first. Create one, change its settings, pause it or restart it, each after a review."
        actions={
          createGate ? (
            <Group justify="flex-end" wrap="nowrap" miw="11rem">
              <PermissionGate verdict={createGate} what="creating a connector">
                <Button size="xs" disabled={createGate.kind === 'blocked'} onClick={() => setCreating(true)}>
                  New connector
                </Button>
              </PermissionGate>
            </Group>
          ) : null
        }
      />
      <Toolbar
        label="Connector filters"
        start={
          <>
            <Select
              label="State"
              placeholder="Any state"
              size="xs"
              w="11rem"
              clearable
              data={CONNECTOR_STATES.map((s) => ({ value: s, label: stateWord(s) }))}
              value={search.state ?? null}
              onChange={(value) => write({ state: value ?? undefined })}
            />
            <TextInput
              label="Name"
              size="xs"
              w="13rem"
              value={q}
              onChange={(e) => {
                setQ(e.currentTarget.value);
                writeQ(e.currentTarget.value);
              }}
            />
          </>
        }
      />
      {unreachable ? (
        <div>
          <Notice
            tone="warning"
            title="The Connect cluster is not reachable"
            action={
              <Link to={`/clusters/${clusterId}/settings?tab=clusters-connection`} className={linkClasses.link}>
                Connection settings
              </Link>
            }
          >
            {sentence(data.reason ?? 'The Connect cluster did not answer.')} {lastSeenWords(data.lastSeenAt)} The
            connectors are not listed because they could not be read, not because there are none.
          </Notice>
        </div>
      ) : null}
      {connectors.isPending ? (
        // The notice above the grid and the grid arrive in one pass, with the rows, so nothing already drawn moves.
        <LoadingState label="Loading connectors" blockSize="12rem" />
      ) : null}
      {data?.truncated ? (
        <div style={{ flexShrink: 0 }}>
          <Notice tone="warning" title="Not every connector is listed">
            Showing {data.shown} connectors. Filter by state or name to find the one you need.
          </Notice>
        </div>
      ) : null}
      {unreachable || connectors.isPending ? null : (
        <DataTable
          label="Connectors"
          storageKey="kafka.connect"
          height="fill"
          columns={columns}
          data={data?.items ?? []}
          rowKey={(c) => c.name}
          loading={connectors.isPending}
          error={
            connectors.isError ? (
              <ErrorState error={connectors.error} onRetry={() => void connectors.refetch()} />
            ) : undefined
          }
          empty={connectorsEmpty(filtered, () => {
            setQ('');
            write({ state: undefined, q: undefined });
          })}
        />
      )}

      <ConnectConfigDialog
        clusterId={clusterId}
        connector={null}
        opened={creating}
        onClose={() => setCreating(false)}
        onReview={(next) => {
          setCreating(false);
          setOp(next);
        }}
      />
      <ConnectReview clusterId={clusterId} op={op} onClose={() => setOp(null)} />
    </Page>
  );
}
