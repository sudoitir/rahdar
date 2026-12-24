import { Ago } from '../../kernel/time/Ago.tsx';
import type { Column, ColumnKind, ColumnPriority } from '../../ui/table/index.ts';
import type { GraphColumn, GraphFact, GraphMeasure, GraphNode, TopologyGraph } from './api.ts';
import { factOf, factWords, isOwnFact, measureCellWords, NOT_REPORTED, placingGroup } from './graphFacts.ts';

/** The table's priorities have three steps; the topology's four fold the middle two together. */
const PRIORITY: Record<GraphColumn['priority'], ColumnPriority> = {
  essential: 'essential',
  high: 'high',
  normal: 'high',
  low: 'low',
};

/** One row of the table: a node, with the group that places it. */
export interface TopologyRow {
  node: GraphNode;
  group: string;
}

export function rowsOf(graph: TopologyGraph): TopologyRow[] {
  return graph.nodes.map((node) => ({ node, group: placingGroup(graph, node)?.label ?? '' }));
}

/** What a fact sorts on; null when it has nothing, which sorts after every value whichever way the column runs. */
const sortValue = (fact: GraphFact | undefined): string | number | null => fact?.sort ?? fact?.value ?? null;

/** A time fact is aged against `now`; its raw timestamp is what sorts. */
function factColumn(column: GraphColumn, now: number): Column<TopologyRow> {
  const sortable = column.key.replaceAll(/[^A-Za-z0-9]/g, '');
  const timestamp = (row: TopologyRow) => {
    const value = sortValue(factOf(row.node, column.key));
    if (value === null) return Number.NaN;
    return typeof value === 'number' ? value : Date.parse(value);
  };
  return {
    id: `fact-${column.key}`,
    header: column.label,
    accessor: (row) => factWords(factOf(row.node, column.key)),
    cell:
      column.kind === 'time'
        ? (row) => {
            const at = timestamp(row);
            return Number.isFinite(at) ? <Ago at={new Date(at).toISOString()} now={now} /> : <>{NOT_REPORTED}</>;
          }
        : undefined,
    kind: column.kind as ColumnKind,
    priority: PRIORITY[column.priority],
    sortKey: `fact${sortable}`,
  };
}

/** The measures any node reports, in the order the nodes first state them. */
function measureColumns(graph: TopologyGraph): Array<Pick<GraphMeasure, 'key' | 'label'>> {
  const seen = new Map<string, Pick<GraphMeasure, 'key' | 'label'>>();
  for (const node of graph.nodes)
    for (const m of node.measures) if (!seen.has(m.key)) seen.set(m.key, { key: m.key, label: m.label });
  return [...seen.values()];
}

const measureOf = (row: TopologyRow, key: string) => row.node.measures.find((m) => m.key === key);

/**
 * The topology table's columns: the node, its state, its role and group, one column for every load figure
 * any node reports, then the fact columns the server declares. The same words as the box and the panel.
 * The node identifies a row and is never hidden; `now` ages a time fact, so a view builds its columns again
 * when its clock ticks.
 */
/** The width, in characters, that shows every value whole: what tells two rows apart is never shortened. */
const whole = (rows: TopologyRow[], text: (row: TopologyRow) => string, cap: number) =>
  Math.min(cap, Math.max(8, ...rows.map((r) => text(r).length)));

/**
 * The topology table's columns: the node, its state, role and group, one column for every load figure any node
 * reports, then the fact columns the server declares that the table does not already state. The same words as the
 * box and the panel. The node identifies a row and is never hidden; the node, state, role and group columns are as
 * wide as their longest value, so no ellipsis hides what distinguishes two rows. `now` ages a time fact, so a view
 * builds its columns again when its clock ticks.
 */
export function topologyColumns(graph: TopologyGraph, now: number): Column<TopologyRow>[] {
  const rows = rowsOf(graph);
  const own = (text: (row: TopologyRow) => string, cap: number) => {
    const width = whole(rows, text, cap);
    return { min: width, max: width + 2 };
  };
  return [
    {
      id: 'node',
      header: 'Node',
      accessor: (r) => r.node.name,
      // Shortened in the middle when it must be, so the end that tells siblings apart stays visible.
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'node',
      ...own((r) => r.node.name, 32),
    },
    {
      id: 'state',
      groupable: true,
      header: 'State',
      accessor: (r) => r.node.state,
      kind: 'text',
      priority: 'essential',
      sortKey: 'state',
      ...own((r) => r.node.state, 24),
    },
    {
      id: 'role',
      groupable: true,
      header: 'Role',
      accessor: (r) => r.node.role,
      kind: 'text',
      priority: 'high',
      sortKey: 'role',
      ...own((r) => r.node.role, 24),
    },
    {
      id: 'group',
      groupable: true,
      header: 'Group',
      accessor: (r) => r.group,
      kind: 'text',
      priority: 'high',
      sortKey: 'group',
      ...own((r) => r.group, 24),
    },
    ...measureColumns(graph).map((m): Column<TopologyRow> => ({
      id: `measure-${m.key}`,
      header: m.label,
      accessor: (r) => {
        const measure = measureOf(r, m.key);
        return measure ? measureCellWords(measure) : NOT_REPORTED;
      },
      kind: 'text',
      priority: 'low',
      sortKey: `measure${m.key}`,
    })),
    ...graph.columns.filter((c) => !isOwnFact(c)).map((c) => factColumn(c, now)),
  ];
}

/** The rows in the order `sort` asks for (a column's `sortKey`, `-` for descending); the graph's order when there is none. */
export function sortTopology(rows: TopologyRow[], graph: TopologyGraph, sort: string | undefined): TopologyRow[] {
  const key = sort?.replace(/^-/, '');
  if (!key) return rows;
  const fact = graph.columns.find((c) => `fact${c.key.replaceAll(/[^A-Za-z0-9]/g, '')}` === key);
  let by: ((r: TopologyRow) => string | number | null) | undefined;
  if (fact) by = (r) => sortValue(factOf(r.node, fact.key));
  else if (key.startsWith('measure')) by = (r) => measureOf(r, key.slice('measure'.length))?.value ?? null;
  else
    by = {
      node: (r: TopologyRow) => r.node.name,
      state: (r: TopologyRow) => r.node.state,
      role: (r: TopologyRow) => r.node.role,
      group: (r: TopologyRow) => r.group,
    }[key];
  if (!by) return rows;
  const dir = sort?.startsWith('-') ? -1 : 1;
  const value = by;
  return [...rows].sort((a, b) => {
    const x = value(a);
    const y = value(b);
    // A row with nothing to sort on is last, ascending or descending.
    if (x === null || y === null)
      return Number(x === null) - Number(y === null) || a.node.name.localeCompare(b.node.name);
    const order = typeof x === 'number' && typeof y === 'number' ? x - y : String(x).localeCompare(String(y));
    return dir * order || a.node.name.localeCompare(b.node.name);
  });
}
