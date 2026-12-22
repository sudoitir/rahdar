import classes from './NodeGlyph.module.css';
import { channelPath } from './shape.ts';

/** How a node stands: it serves, it stands by for one that does, or it does not answer. */
export type NodeState = 'serving' | 'standby' | 'silent';

/**
 * A node: one tile with the mark's corners, never a lane, because nothing queues in it. Full while it serves, its outline
 * while it stands by, crossed out in red when it does not answer. The words beside it say the same.
 */
export function NodeGlyph({ state }: Readonly<{ state: NodeState }>) {
  return (
    <svg width={12} height={12} viewBox="-0.5 -0.5 12 12" className={classes.node} data-state={state} aria-hidden>
      <path d={channelPath(0.5, 10, 11, 4)} />
      {state === 'silent' ? <path d="M3.5 3.5L7.5 7.5M7.5 3.5L3.5 7.5" /> : null}
    </svg>
  );
}
