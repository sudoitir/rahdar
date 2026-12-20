import { useEffect, useRef, useState, type RefObject } from 'react';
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
import { factOf } from './graphFacts.ts';
import { TopologyAttention, TopologyFigures, TopologyHealth, TopologyNotes } from './TopologyHealth.tsx';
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
 * The topology of a cluster of any system: a health summary in words, the nodes as tiles in their groups with the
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

  let body;
  if (cluster.isPending) {
    body = <TopologySkeleton />;
  } else if (failure instanceof ApiError && failure.status === 409) {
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
    body = (
      <TopologyBody
        clusterId={clusterId}
        graph={graph}
        search={search}
        setSearch={setSearch}
        systemName={cluster.data?.system.name ?? graph.system}
        credentialRejected={(cluster.data?.health.credentialRejections.length ?? 0) > 0}
      />
    );
  }
  // The switch is offered only while there is something to switch: never on loading, error, refusal or empty.
  const switchable = !cluster.isPending && !failure && graph !== undefined && graph.nodes.length > 0;

  return (
    <Page>
      <PageHeader
        title="Topology"
        description="The nodes of this cluster in their groups, how each is, and what needs attention."
        actions={
          // The switch's room is held from the first paint, so its arrival never narrows the title column and rewraps
          // the description (an 18 px shift at 200% zoom). Until there is something to switch it is not drawn, read
          // or reachable.
          <div
            className={switchable ? undefined : styles.held}
            aria-hidden={switchable ? undefined : true}
            inert={!switchable || undefined}
          >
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
          </div>
        }
      />
      <div className={styles.frame}>{body}</div>
    </Page>
  );
}

/**
 * Scrolls the chosen node's panel into view when it is off screen (it sits below the diagram at a narrow width or high
 * zoom), by the least that shows it, after the choice has drawn. Already in view, nothing moves. Smooth unless the
 * operator asked for reduced motion.
 */
function bringIntoView(element: HTMLElement | null) {
  requestAnimationFrame(() => {
    if (!element) return;
    const r = element.getBoundingClientRect();
    if (r.top >= 0 && r.top < window.innerHeight - 48) return;
    const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    element.scrollIntoView({ block: 'nearest', behavior: reduce ? 'auto' : 'smooth' });
  });
}

/** Whether the panel has more below what it shows, so its foot fades and says it scrolls. */
function useScrollsBelow(ref: RefObject<HTMLElement | null>, key: unknown): boolean {
  const [more, setMore] = useState(false);
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const check = () => setMore(el.scrollHeight - el.scrollTop - el.clientHeight > 1);
    check();
    el.addEventListener('scroll', check, { passive: true });
    const observer = new ResizeObserver(check);
    observer.observe(el);
    if (el.firstElementChild) observer.observe(el.firstElementChild);
    return () => {
      el.removeEventListener('scroll', check);
      observer.disconnect();
    };
  }, [ref, key]);
  return more;
}

/** The strip and notices, the graph or the table beside the panel of the chosen node, and what needs attention. */
function TopologyBody({
  clusterId,
  graph,
  search,
  setSearch,
  systemName,
  credentialRejected,
}: Readonly<{
  clusterId: string;
  graph: TopologyGraph;
  search: TopologySearch;
  setSearch: SetSearch;
  systemName: string;
  credentialRejected: boolean;
}>) {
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

  const aside = useRef<HTMLElement>(null);
  const select = (nodeId: string | null, viaKeyboard = false) => {
    setByKeyboard(viaKeyboard ? nodeId : null);
    setSearch({ node: nodeId ?? undefined });
    if (nodeId) bringIntoView(aside.current);
  };
  const more = useScrollsBelow(aside, selectedId);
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
      <TopologyHealth graph={graph} clusterId={clusterId} credentialRejected={credentialRejected} />
      <TopologyFigures graph={graph} systemName={systemName} />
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
              handle={diagramHandle}
            />
          )}
        </div>
        <aside ref={aside} className={styles.aside} aria-label="Chosen node" data-more={more || undefined}>
          {panel}
        </aside>
      </div>
      {/* Below the diagram: a refresh that adds an item must not move a tile (cluster-topology spec). The health card
          above says how many items are open. */}
      <TopologyAttention graph={graph} clusterId={clusterId} />
      <TopologyNotes graph={graph} clusterId={clusterId} />
      <TopologyNotices graph={graph} />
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
