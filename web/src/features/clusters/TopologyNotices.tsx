import { Notice } from '../../ui/Notice.tsx';
import type { TopologyGraph } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

/**
 * What limits the drawing, in words, below the diagram, where a notice that comes or goes cannot move a tile: the edges
 * left out by the cap. A node that did not answer, names held back from the caller and the incomplete read are in the
 * health summary and the attention list above, where the operator reads what is wrong.
 */
export function TopologyNotices({ graph }: Readonly<{ graph: TopologyGraph }>) {
  return graph.omittedEdges > 0 ? (
    <Notice
      tone="info"
      title={`${formatNumber(graph.omittedEdges)} ${graph.omittedEdges === 1 ? 'link' : 'links'} not listed`}
    >
      The topology lists as many links as it can read at once and leaves these out. The table still lists every node.
    </Notice>
  ) : null;
}
