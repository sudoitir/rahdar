import { Notice } from '../../ui/Notice.tsx';
import { stateKindOf } from '../../ui/graph/state.ts';
import type { TopologyGraph } from './api.ts';

/** Nodes named one by one in the partial-read notice; a rack down is not twenty lines. */
const NAMED_UP_TO = 5;

/**
 * What limits the read, in words, below the diagram, where a notice that comes or goes cannot move a tile: a part that did not answer, edges left out by the cap,
 * names held back from the caller, and the system's own notes. A read that is not whole is never drawn as if it were.
 */
export function TopologyNotices({ graph }: Readonly<{ graph: TopologyGraph }>) {
  // The nodes that did not answer, each with the reason the system gave: the notice names them, as the strip only counts.
  const unanswered = graph.nodes.filter((node) => stateKindOf(node) === 'down' && node.kind !== 'external');
  const named = unanswered.filter((node) => !graph.incompleteReason?.includes(node.name));
  // A node with its own row under Needs attention, just below, is said there with its reason, not here again.
  const listed = new Set(graph.attention.map((row) => row.subject));
  const below = named.filter((node) => listed.has(node.name));
  const here = named.filter((node) => !listed.has(node.name));
  return (
    <>
      {graph.complete ? null : (
        <Notice tone="warning" title="Partial read">
          {graph.incompleteReason ?? 'Part of the cluster could not be read.'}
          {here.slice(0, NAMED_UP_TO).map((node) => (
            <div key={node.id}>
              {node.name} did not answer{node.reason ? ': ' + node.reason : ''}
            </div>
          ))}
          {here.length > NAMED_UP_TO ? (
            <div>and {here.length - NAMED_UP_TO} more did not answer: the table lists them</div>
          ) : null}
          {below.length > 0 ? (
            <div>
              {below.length === 1
                ? below[0].name + ' did not answer: Needs attention says why.'
                : below.length + ' nodes that did not answer are under Needs attention, each with the reason.'}
            </div>
          ) : null}
        </Notice>
      )}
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
