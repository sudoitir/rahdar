import { BaseEdge, EdgeLabelRenderer, getBezierPath, type EdgeProps } from '@xyflow/react';

import styles from './TopologyCanvas.module.css';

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
  const { label, tone } = data as { label: string | null; tone: string };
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
            style={{ transform: `translate(-50%, -50%) translate(${x}px, ${y}px)` }}
          >
            {label}
          </div>
        </EdgeLabelRenderer>
      ) : null}
    </>
  );
}
