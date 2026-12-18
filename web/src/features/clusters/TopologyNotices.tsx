import { Notice } from '../../ui/Notice.tsx';
import type { TopologyGraph } from './api.ts';
import { partialRead } from './topologyView.ts';

/**
 * What limits the read, in words, below the diagram, where a notice that comes or goes cannot move a tile: a part that
 * did not answer, edges left out by the cap, names held back from the caller, and the system's own notes. A read that is
 * not whole is never drawn as if it were. The notice says what the gap is once; Needs attention, just below, names each
 * node that did not answer (a run of them as one row) with the reason, so the notice does not list them again.
 */
export function TopologyNotices({ graph }: Readonly<{ graph: TopologyGraph }>) {
  const { answered, total } = graph.strip;
  return (
    <>
      {partialRead(graph) ? (
        <Notice tone="warning" title="Partial read">
          {graph.incompleteReason ?? answered + ' of ' + total + ' nodes answered.'}{' '}
          {answered < total ? 'Needs attention names the nodes that did not answer.' : null}
        </Notice>
      ) : null}
      {graph.omittedEdges > 0 ? (
        <Notice
          tone="info"
          title={`${graph.omittedEdges.toLocaleString('en-US')} ${graph.omittedEdges === 1 ? 'link' : 'links'} not listed`}
        >
          The topology lists as many links as it can read at once and leaves these out. The table still lists every
          node.
        </Notice>
      ) : null}
      {graph.withheld.map((w) => (
        <Notice key={w.what} tone="info" title="Names withheld">
          {w.words}
        </Notice>
      ))}
      {graph.notes
        .filter((note) => note.trim() !== graph.incompleteReason?.trim())
        .map((note) => (
          <Notice key={note} tone="info" title="Note">
            {note}
          </Notice>
        ))}
    </>
  );
}
