import type { Figure } from '../../ui/overview/FigureBand.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { FigureBand } from '../../ui/overview/FigureBand.tsx';
import { HealthSummary } from '../../ui/overview/HealthSummary.tsx';
import { AttentionList, type AttentionRow } from '../../ui/overview/AttentionList.tsx';
import { attentionCounts, notesNotListed } from '../../ui/overview/attentionFact.ts';
import type { OverviewLink, OverviewTone } from '../../ui/overview/links.ts';
import type { GraphStripItem, TopologyGraph } from './api.ts';
import { clusterTarget, NOT_REPORTED, toneWords, unitWords } from './graphFacts.ts';
import { partialRead, unreadRows } from './topologyView.ts';

const HEALTH_TONE: Record<TopologyGraph['strip']['tone'], OverviewTone> = {
  ok: 'neutral',
  unknown: 'neutral',
  warn: 'warning',
  danger: 'danger',
};

const FIGURE_TONE = { ok: 'ok', unknown: undefined, warn: 'warn', danger: 'danger' } as const;

/** A strip item as a figure: a floor says "at least", one the system did not report says so and why, never zero. */
function stripFigure(item: GraphStripItem): Figure {
  const known = item.value !== null && item.value !== undefined;
  return {
    key: item.key,
    label: item.label,
    value: item.value === null || item.value === undefined ? null : unitWords(item.unit ?? 'count', item.value),
    atLeast: item.atLeast,
    state: known ? (item.atLeast ? 'estimate' : 'exact') : 'not-reported',
    reason: known ? (item.reason ?? null) : (item.reason ?? NOT_REPORTED),
    tone: FIGURE_TONE[item.tone],
  };
}

const SEVERITY = { danger: 'critical', warn: 'warning', unknown: 'info', ok: 'info' } as const;

/** The findings of the read and the parts that were not read, as attention rows, most severe first as the read sorts them. */
function topologyAttentionRows(graph: TopologyGraph, clusterId: string): AttentionRow[] {
  return [...graph.attention, ...unreadRows(graph)].map((row) => ({
    id: row.id,
    severity: SEVERITY[row.tone],
    subject: row.subject,
    source: 'Topology',
    words: row.words,
    open: row.path ? { label: 'Open', ...clusterTarget(clusterId, row.path) } : null,
  }));
}

/**
 * The cluster's verdict in words, what its attention list adds up to, how many nodes answered, what the system notes,
 * and the counts under it. The one
 * next step is the connection settings, and only when a node's credentials were rejected: the diagram is right here.
 */
export function TopologyHealth({
  graph,
  clusterId,
  credentialRejected,
}: Readonly<{ graph: TopologyGraph; clusterId: string; credentialRejected: boolean }>) {
  const { strip } = graph;
  const rows = topologyAttentionRows(graph, clusterId);
  const counts = attentionCounts(rows);
  const action: OverviewLink | null = credentialRejected
    ? {
        label: 'Open the connection settings',
        to: `/clusters/${clusterId}/settings`,
        search: { tab: 'clusters-connection' },
      }
    : null;
  return (
    <HealthSummary
      verdict={toneWords(strip.tone)}
      verdictLabel="Cluster"
      tone={HEALTH_TONE[strip.tone]}
      attention={counts.length > 0 || !partialRead(graph) ? counts : null}
      facts={[`${strip.answered} of ${strip.total} ${strip.total === 1 ? 'node' : 'nodes'} answered`]}
      // The system's notes are below the diagram (TopologyNotes): a note that comes with a refresh must not move a tile.
      notes={[]}
      action={action}
    />
  );
}

/**
 * What the system notes about this read, below the diagram, where a note that comes or goes cannot move a tile
 * (cluster-topology spec); a note that only repeats an attention row or the incomplete read is left out.
 */
export function TopologyNotes({ graph, clusterId }: Readonly<{ graph: TopologyGraph; clusterId: string }>) {
  const notes = notesNotListed(
    graph.notes.filter((note) => note.trim() !== graph.incompleteReason?.trim()),
    topologyAttentionRows(graph, clusterId),
  );
  if (notes.length === 0) return null;
  return (
    <Notice tone="info" title={notes.length === 1 ? 'Note' : 'Notes'}>
      {notes.length === 1 ? (
        notes[0]
      ) : (
        <ul>
          {notes.map((note) => (
            <li key={note}>{note}</li>
          ))}
        </ul>
      )}
    </Notice>
  );
}

/** The counts under the cluster's verdict, as a band of figures; nothing when the read reported none. */
export function TopologyFigures({ graph, systemName }: Readonly<{ graph: TopologyGraph; systemName: string }>) {
  if (graph.strip.items.length === 0) return null;
  return <FigureBand label={`${systemName} figures`} figures={graph.strip.items.map(stripFigure)} />;
}

/**
 * What needs attention, one row per finding. "Nothing needs attention" is said only of a read that was whole; of a
 * partial read the list says it is incomplete, and why, because an empty list there is an absence, not a fact.
 */
export function TopologyAttention({ graph, clusterId }: Readonly<{ graph: TopologyGraph; clusterId: string }>) {
  const partial = partialRead(graph);
  const rows = topologyAttentionRows(graph, clusterId);
  const notes = [
    ...(partial && rows.length > 0
      ? ['The read is incomplete, so this list may be missing what the unread part would show.']
      : []),
    ...graph.withheld.map((w) => w.words),
    ...(partial && graph.incompleteReason ? [graph.incompleteReason] : []),
  ];
  return <AttentionList rows={rows} complete={!partial} notes={notes} />;
}
