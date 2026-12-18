import { useRef, useState } from 'react';
import { Button, SegmentedControl } from '@mantine/core';
import { useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { ApiError } from '../../kernel/api/request.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { AddManagementUrl } from './AddManagementUrl.tsx';
import { useCluster, useTopologyGraph, type TopologyGraph } from './api.ts';
import { AttentionSection } from './AttentionSection.tsx';
import { factOf } from './graphFacts.ts';
import { HealthStrip } from './HealthStrip.tsx';
import { NodePanel, NodePanelMissing, NodePanelPlaceholder } from './NodePanel.tsx';
import { TopologyGroups, type DiagramHandle } from './TopologyGroups.tsx';
import { TopologyNotices } from './TopologyNotices.tsx';
import { TopologySkeleton } from './TopologySkeleton.tsx';
import { TopologyTable, type TableHandle } from './TopologyTable.tsx';
import type { TopologySearch } from './topologySearch.ts';
import { useTopologyDiagram } from './useTopologyDiagram.ts';
import styles from './Topology.module.css';

type SetSearch = (patch: Partial<Record<keyof TopologySearch, unknown>>) => void;

/**
 * The reason a query has nothing to show, once it has failed at least once: retrying is TanStack's
 * business, but the operator should read the cause now rather than a loader that outlasts the retries.
 * A query that has data keeps showing it through a failed refresh.
 */
function failureOf(query: { data: unknown; error: unknown; failureCount: number; failureReason: unknown }) {
  if (query.data !== undefined) return null;
  return query.error ?? (query.failureCount > 0 ? query.failureReason : null);
}

/**
 * The topology of a cluster of any system: a health strip in words, the nodes as tiles in their groups with the
 * links stated in words, the chosen node's panel, a table that states the same facts, and what needs attention.
 * Everything is read from one neutral model the server derives, so the diagram, the panel and the table cannot
 * disagree. The chosen node and the view live in the address.
 */
export function TopologyView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const search = useSearch({ strict: false }) as TopologySearch;
  const navigate = useNavigate();
  const topology = useTopologyGraph(clusterId);
  // The cluster's header above this page says whether it needs attention once the cluster has been read. The page waits
  // for the same read (one request, shared), so the banner is there when the page appears and pushes nothing down.
  const cluster = useCluster(clusterId);

  const setSearch: SetSearch = (patch) => {
    void navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }) });
  };
  const failure = failureOf(topology);
  const view = search.view ?? 'graph';
  const graph = topology.data;

  if (cluster.isPending) {
    return (
      <Page>
        <div className={styles.frame}>
          <TopologySkeleton />
        </div>
      </Page>
    );
  }

  let body;
  if (failure instanceof ApiError && failure.status === 409) {
    // This system has no topology source: say so with the server's reason; trying again cannot help.
    body = <ErrorState error={failure} next="This cluster's system does not provide a topology." />;
  } else if (failure) {
    body = <ErrorState error={failure} onRetry={() => void topology.refetch()} />;
  } else if (graph === undefined) {
    body = <TopologySkeleton />;
  } else if (graph.strip.answered === 0 && graph.nodes.length === 0) {
    body = (
      <EmptyState
        kind="empty"
        title="No node has answered"
        description={
          <>
            <span>
              Rahdar learns a cluster's topology from the first broker it reaches. Nothing has answered on this
              cluster's address yet; Rahdar keeps looking and lists the nodes here as they answer.
            </span>
            {graph.incompleteReason ? (
              <>
                {' '}
                <span>{graph.incompleteReason}</span>
              </>
            ) : null}
          </>
        }
        action={
          <Button size="xs" variant="default" onClick={() => void topology.refetch()}>
            Retry
          </Button>
        }
      />
    );
  } else {
    body = <TopologyBody clusterId={clusterId} graph={graph} search={search} setSearch={setSearch} />;
  }

  return (
    <Page>
      <PageHeader
        title="Topology"
        description="The nodes of this cluster in their groups, how each is, and what needs attention."
        actions={
          <SegmentedControl
            size="xs"
            aria-label="Show as"
            data={[
              { value: 'graph', label: 'Diagram' },
              { value: 'table', label: 'Table' },
            ]}
            value={view}
            onChange={(value) => setSearch({ view: value === 'table' ? 'table' : undefined })}
          />
        }
      />
      <div className={styles.frame}>{body}</div>
    </Page>
  );
}

/** The strip and notices, the graph or the table beside the panel of the chosen node, and what needs attention. */
function TopologyBody({
  clusterId,
  graph,
  search,
  setSearch,
}: Readonly<{ clusterId: string; graph: TopologyGraph; search: TopologySearch; setSearch: SetSearch }>) {
  useDisplayZone();
  const diagramHandle = useRef<DiagramHandle>(null);
  const selectedId = search.node ?? null;
  // The diagram's open groups and tier belong to the page, so switching to the table and back keeps them.
  const diagram = useTopologyDiagram(graph, selectedId);
  const table = useRef<TableHandle>(null);
  const [addingFor, setAddingFor] = useState<string | null>(null);
  // The node whose panel was opened by a key, so focus moves into it; a pointer leaves focus where it is.
  const [byKeyboard, setByKeyboard] = useState<string | null>(null);
  const node = selectedId ? graph.nodes.find((n) => n.id === selectedId) : undefined;
  const adding = addingFor ? graph.nodes.find((n) => n.id === addingFor) : undefined;

  const select = (nodeId: string | null, viaKeyboard = false) => {
    setByKeyboard(viaKeyboard ? nodeId : null);
    setSearch({ node: nodeId ?? undefined });
  };
  const close = () => {
    const id = selectedId;
    select(null);
    // Focus goes back to where the node was chosen: its tile in the diagram, its row in the table.
    if (!id) return;
    if (search.view === 'table') table.current?.focusRow(id);
    else diagramHandle.current?.focusNode(id);
  };

  let panel;
  if (!selectedId) panel = <NodePanelPlaceholder />;
  else if (node) {
    panel = (
      <NodePanel
        key={node.id}
        graph={graph}
        node={node}
        clusterId={clusterId}
        focusOnOpen={byKeyboard === node.id}
        onAddManagementUrl={() => setAddingFor(node.id)}
        onClose={close}
      />
    );
  } else panel = <NodePanelMissing onClear={() => select(null)} />;

  return (
    <div className={styles.stack}>
      <HealthStrip strip={graph.strip} />
      <div className={styles.body}>
        <div className={styles.main}>
          {search.view === 'table' ? (
            <div className={styles.tableFrame}>
              <TopologyTable
                graph={graph}
                selectedId={selectedId}
                sort={search.sort}
                onSortChange={(sort) => setSearch({ sort })}
                onSelect={(id) => select(id)}
                handle={table}
              />
            </div>
          ) : (
            <TopologyGroups
              graph={graph}
              clusterId={clusterId}
              diagram={diagram}
              selectedId={selectedId}
              onSelect={select}
              onShowTable={() => setSearch({ view: 'table' })}
              handle={diagramHandle}
            />
          )}
        </div>
        <aside className={styles.aside} aria-label="Chosen node">
          {panel}
        </aside>
      </div>
      <TopologyNotices graph={graph} />
      <AttentionSection graph={graph} clusterId={clusterId} />
      <AddManagementUrl
        clusterId={clusterId}
        endpoint={
          adding
            ? {
                id: adding.endpointIds[0] ?? adding.id,
                name: adding.name,
                coreUrl: factOf(adding, 'address')?.value ?? null,
              }
            : null
        }
        opened={adding !== undefined}
        onClose={() => setAddingFor(null)}
      />
    </div>
  );
}
