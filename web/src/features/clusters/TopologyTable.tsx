import { useMemo } from 'react';

import { useServerNow } from '../../kernel/time/time.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { TopologyGraph } from './api.ts';
import { rowsOf, sortTopology, topologyColumns, type TopologyRow } from './topologyColumns.tsx';
import styles from './Topology.module.css';

const rowKey = (row: TopologyRow) => row.node.id;

/**
 * The topology as a table: every node the graph draws, with the same words in the same order (the graph's text
 * equivalent, and the view that stays whole when the diagram is reduced or capped). Choosing a row chooses the node,
 * as choosing its box does.
 */
export function TopologyTable({
  graph,
  selectedId,
  sort,
  onSortChange,
  onSelect,
}: Readonly<{
  graph: TopologyGraph;
  selectedId: string | null;
  sort: string | undefined;
  onSortChange: (sort: string | undefined) => void;
  onSelect: (nodeId: string) => void;
}>) {
  const now = useServerNow(5_000);
  const columns = useMemo(() => topologyColumns(graph, now), [graph, now]);
  const rows = useMemo(() => sortTopology(rowsOf(graph), graph, sort), [graph, sort]);
  return (
    <DataTable
      label="Nodes"
      storageKey="topology.nodes"
      height="fill"
      columns={columns}
      data={rows}
      rowKey={rowKey}
      sort={sort}
      onSortChange={onSortChange}
      onRowClick={(row) => onSelect(row.node.id)}
      rowClassName={(row) => (row.node.id === selectedId ? styles.selectedRow : undefined)}
      empty={
        <EmptyState
          kind="empty"
          title="No node has answered yet"
          description="Rahdar lists a node here as soon as it answers."
        />
      }
    />
  );
}
