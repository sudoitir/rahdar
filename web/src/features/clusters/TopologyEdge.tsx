import { BaseEdge, EdgeLabelRenderer, getBezierPath, type EdgeProps } from '@xyflow/react';

import styles from './TopologyCanvas.module.css';

/** The vertical pitch of chips that share a gap: a chip's height and a little air. */
const CHIP_PITCH = 28;

/** How far from a box a chip sits in the gap beside it: half of the gap between two boxes. */
const GAP_CHIP = 26;

/**
 * A line between two boxes. Its words sit on a chip drawn above the boxes, never under one, so an edge's state is
 * readable wherever it crosses; the chip is HTML, in React Flow's label layer.
 */
export function LinkEdge({
  id,
  sourceX,
  sourceY,
  targetX,
  targetY,
  sourcePosition,
  targetPosition,
  markerStart,
  markerEnd,
  style,
  data,
}: EdgeProps) {
  const [path, x, y] = getBezierPath({ sourceX, sourceY, sourcePosition, targetX, targetY, targetPosition });
  const { label, tone, title, slot, slots, span } = data as {
    label: string | null;
    tone: string;
    title: string;
    slot: number;
    slots: number;
    span: number;
  };
  // Chips of lines through the same gap are spread one above another.
  // A line that crosses a column puts its chip in the first gap beside its source, not at its middle, which is over a box.
  const at = span > 1 ? sourceX + Math.sign(targetX - sourceX) * GAP_CHIP : x;
  const dy = (slot - (slots - 1) / 2) * CHIP_PITCH;
  return (
    <>
      <BaseEdge
        id={id}
        path={path}
        markerStart={markerStart}
        markerEnd={markerEnd}
        style={style}
        interactionWidth={0}
      />
      {label ? (
        <EdgeLabelRenderer>
          <div
            className={styles.edgeLabel}
            data-tone={tone}
            title={title}
            style={{ transform: `translate(-50%, -50%) translate(${at}px, ${y + dy}px)` }}
          >
            {label}
          </div>
        </EdgeLabelRenderer>
      ) : null}
    </>
  );
}
