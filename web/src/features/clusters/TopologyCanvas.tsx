import {
  useCallback,
  useEffect,
  useId,
  useImperativeHandle,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type CSSProperties,
  type KeyboardEvent,
  type Ref,
} from 'react';
import {
  Background,
  BackgroundVariant,
  MiniMap,
  ReactFlow,
  ReactFlowProvider,
  useStore,
  useReactFlow,
  useStoreApi,
} from '@xyflow/react';
import { Button, Text, VisuallyHidden, useComputedColorScheme } from '@mantine/core';

import { useSlot } from '../../kernel/slots.ts';
import { Notice } from '../../ui/Notice.tsx';
import { ViewControls } from '../../ui/graph/ViewControls.tsx';
import type { TopologyGraph } from './api.ts';
import { edgeSentence, presenceChange, stateChange } from './graphFacts.ts';
import {
  DENSE_NODE_H,
  DENSE_THRESHOLD,
  LABEL_EDGE_LIMIT,
  NODE_H,
  NODE_MARKS,
  NODE_W,
  drawEdges,
  layout,
} from './layout.ts';
import { CanvasContext, type CanvasValue } from './canvasContext.ts';
import { useGeometry } from './useGeometry.ts';
import { LinkEdge } from './TopologyEdge.tsx';
import { BoxNode, FrameNode, QuorumNode } from './TopologyBoxes.tsx';
import styles from './TopologyCanvas.module.css';

/** What the fit button does: the whole diagram in the frame, never magnified past natural size. */
const FIT_ALL = { padding: 0.15, maxZoom: 1 };

/**
 * The least scale the diagram opens at: below it the text of a box is too small to read at a glance. A diagram
 * larger than its frame opens at this scale from its start, says so, and is panned; `Fit` shows all of it.
 */
const READABLE = 0.85;
const FIT_PAD = 24;

/** Where and how large the diagram opens in a frame: at least READABLE, centred when it all fits, else from its start. */
function readableView(width: number, height: number, bounds: { width: number; height: number }) {
  const room = { width: width - 2 * FIT_PAD, height: height - 2 * FIT_PAD };
  const fitAll = Math.min(room.width / bounds.width, room.height / bounds.height, 1);
  const zoom = Math.max(fitAll, READABLE);
  const fits = bounds.width * zoom <= room.width && bounds.height * zoom <= room.height;
  return {
    zoom,
    x: fits ? (width - bounds.width * zoom) / 2 : FIT_PAD,
    y: fits ? (height - bounds.height * zoom) / 2 : FIT_PAD,
    cropped: fitAll < READABLE,
  };
}

/** The overview map needs a frame this wide, or it would cover the boxes it overviews. */
const MINIMAP_MIN_WIDTH = 720;

/** Past this many nodes an overview map earns its place. */
const MINIMAP_FROM = 8;

const nodeTypes = { box: BoxNode, frame: FrameNode, quorum: QuorumNode };
const edgeTypes = { link: LinkEdge };

/** What a parent can ask of the canvas: put the keyboard focus back on a node's box. */
export interface CanvasHandle {
  focusNode: (id: string) => void;
}

/** Where `id` sits among the keyboard columns. */
function locate(columns: string[][], id: string): { column: number; row: number } | null {
  for (const [column, ids] of columns.entries()) {
    const row = ids.indexOf(id);
    if (row >= 0) return { column, row };
  }
  return null;
}

/** The box a key moves to from `id`: across columns with left and right, within a column with up and down, the ends with Home and End. */
function moveTo(columns: string[][], key: string, id: string): string | null {
  const order = columns.flat();
  if (key === 'Home') return order[0] ?? null;
  if (key === 'End') return order.at(-1) ?? null;
  const at = locate(columns, id);
  const step = (
    { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] } as Record<string, number[]>
  )[key];
  if (!at || !step) return null;
  const column = Math.min(columns.length - 1, Math.max(0, at.column + step[0]));
  const ids = columns[column];
  const row = Math.min(ids.length - 1, Math.max(0, step[0] === 0 ? at.row + step[1] : at.row));
  return ids[row] ?? null;
}

function Legend({ graph }: Readonly<{ graph: TopologyGraph }>) {
  const featureMarks = useSlot('topology.node.marks');
  const marks = NODE_MARKS.filter((m) => graph.nodes.some((n) => n.mark === m.kind));
  const hasEdges = graph.edges.length > 0;
  return (
    <div className={styles.legend}>
      {marks.map((m) => (
        <span key={m.kind} className={styles.legendItem}>
          <span className={styles.mark} data-kind={m.kind} aria-hidden="true" />
          <span>{m.label}</span>
        </span>
      ))}
      {featureMarks.length > 0 && graph.nodes.some((n) => n.endpointIds.length > 0) ? (
        <span className={styles.legendItem}>
          <span className={styles.alertDot} aria-hidden="true" />
          <span>an alert is firing on the node</span>
        </span>
      ) : null}
      {graph.nodes.some((n) => n.kind === 'external') ? (
        <span className={styles.legendItem}>
          <span className={styles.legendBox} aria-hidden="true" />
          <span>
            dashed box: outside this cluster, named by host and port; "Not linked" means no link or shovel of this
            cluster reports a state for it
          </span>
        </span>
      ) : null}
      {hasEdges ? (
        <>
          <span className={styles.legendItem}>
            <span className={styles.legendEdge} data-tone="ok" aria-hidden="true" />
            <span>in step</span>
          </span>
          <span className={styles.legendItem}>
            <span className={styles.legendEdge} data-tone="warn" aria-hidden="true" />
            <span>needs attention</span>
          </span>
          <span className={styles.legendItem}>
            <span className={styles.legendEdge} data-tone="danger" data-broken aria-hidden="true" />
            <span>broken or failed</span>
          </span>
          <span className={styles.legendItem}>an arrow points from source to destination</span>
        </>
      ) : null}
      {graph.edges.length > LABEL_EDGE_LIMIT ? (
        <span className={styles.legendItem}>Lines in trouble, and the chosen node's, are labelled.</span>
      ) : null}
    </div>
  );
}

/** States the bound of the full drawing, and offers the table, which lists every node in full. */
function ReducedDetail({ count, onShowTable }: Readonly<{ count: number; onShowTable?: () => void }>) {
  return (
    <Notice
      title="Reduced boxes"
      action={
        onShowTable ? (
          <Button size="xs" variant="default" onClick={onShowTable}>
            Show as table
          </Button>
        ) : undefined
      }
    >
      This cluster has {count} nodes, more than the {DENSE_THRESHOLD} drawn in full. Each box shows its name, state and
      role; the load figures and the reasons are in the node's panel and in the table, which lists every node.
    </Notice>
  );
}

/**
 * The boxes and arrows in React Flow's pane, with the canvas's own keyboard model. It is one tab stop: arrow keys move
 * between the boxes in their columns, Home and End go to the first and the last, Enter chooses the focused box and
 * Escape clears the choice and keeps focus where it is. A box focused from the keyboard is kept in view without
 * animation; a click on the pane clears the choice. Boxes are placed from ids, groups and marks alone, so a refresh
 * that changes a figure or a word moves none of them.
 */
function Flow({
  graph,
  clusterId,
  selectedId,
  onSelect,
  onShowTable,
  handle,
}: Readonly<{
  graph: TopologyGraph;
  clusterId: string;
  selectedId: string | null;
  onSelect: (nodeId: string | null, viaKeyboard: boolean) => void;
  onShowTable: () => void;
  handle?: Ref<CanvasHandle>;
}>) {
  const flow = useReactFlow();
  const store = useStoreApi();
  const colorMode = useComputedColorScheme('dark', { getInitialValueInEffect: false });
  const proOptions = useMemo(() => ({ hideAttribution: true }), []);
  const geometry = useGeometry(graph);
  const placed = useMemo(() => layout(graph, geometry), [graph, geometry]);
  const edges = useMemo(() => drawEdges(graph, placed, selectedId), [graph, placed, selectedId]);
  const order = useMemo(() => placed.columns.flat(), [placed.columns]);
  const [focused, setFocused] = useState<string | null>(null);
  // Whether the diagram opened larger than its frame, at a size that can be read.
  const [cropped, setCropped] = useState(false);
  const keysId = useId();
  const wrapper = useRef<HTMLDivElement>(null);
  const elements = useRef(new Map<string, HTMLButtonElement>());
  // Whether the operator has moved the view since the canvas last fitted itself, which a refit would undo.
  const operatorMoved = useRef(false);
  // The frame has its size once React Flow has measured its pane; the fit needs that and nothing of the boxes.
  const sized = useStore((state) => state.width > 0 && state.height > 0);
  const roomy = useStore((state) => state.width >= MINIMAP_MIN_WIDTH);
  const tabStop = [focused, selectedId].find((id) => id && order.includes(id)) ?? order[0] ?? null;
  const boxH = placed.dense ? DENSE_NODE_H : NODE_H;

  // What a screen reader hears when the read changes: boxes that came or went, and the chosen node's new state.
  const [seen, setSeen] = useState({ graph, message: '' });
  if (seen.graph !== graph) {
    setSeen({
      graph,
      message: presenceChange(seen.graph, graph) ?? stateChange(seen.graph, graph, selectedId) ?? seen.message,
    });
  }

  useImperativeHandle(
    handle,
    () => ({ focusNode: (id) => elements.current.get(id)?.focus({ preventScroll: true }) }),
    [],
  );

  /** Brings a box fully into view, at the zoom the operator has, only when it is not already. */
  const keepInView = useCallback(
    (id: string) => {
      const node = flow.getInternalNode(id);
      if (!node) return;
      const { x, y } = node.internals.positionAbsolute;
      const { width, height, transform } = store.getState();
      const [tx, ty, zoom] = transform;
      const left = x * zoom + tx;
      const top = y * zoom + ty;
      if (left >= 0 && top >= 0 && left + NODE_W * zoom <= width && top + boxH * zoom <= height) return;
      operatorMoved.current = true;
      void flow.setCenter(x + NODE_W / 2, y + boxH / 2, { zoom, duration: 0 });
    },
    [flow, store, boxH],
  );

  // Open at a readable size when the set of boxes changes, unless the operator has moved the view since.
  const fitKey = `${graph.signature}|${graph.nodes.length}`;
  const { bounds } = geometry;
  useEffect(() => {
    if (!sized || operatorMoved.current) return;
    const { width, height } = store.getState();
    const { x, y, zoom } = readableView(width, height, bounds);
    void flow.setViewport({ x, y, zoom }, { duration: 0 });
  }, [flow, store, fitKey, sized, bounds]);

  // Whether it is cropped is known before the first paint, from the frame's own size, so the line that says so
  // is there from the first frame and moves nothing below it when it appears.
  useLayoutEffect(() => {
    const frame = wrapper.current;
    if (frame) setCropped(readableView(frame.clientWidth, frame.clientHeight, bounds).cropped);
  }, [bounds]);

  /** The canvas's keyboard model, on the box that has focus (a button, so the listener is on a control). */
  const onKeyDown = useCallback(
    (current: string, event: KeyboardEvent<HTMLButtonElement>) => {
      if (event.key === 'Escape') {
        if (selectedId) event.preventDefault();
        if (selectedId) onSelect(null, false);
        return;
      }
      const next = moveTo(placed.columns, event.key, current);
      if (!next) return;
      event.preventDefault();
      elements.current.get(next)?.focus({ preventScroll: true });
    },
    [placed.columns, selectedId, onSelect],
  );

  const value = useMemo<CanvasValue>(
    () => ({
      clusterId,
      tabStop,
      selectedId,
      register: (id, element) => {
        if (element) elements.current.set(id, element);
        else elements.current.delete(id);
      },
      focus: (id, fromKeyboard) => {
        setFocused(id);
        if (fromKeyboard) keepInView(id);
      },
      keyDown: onKeyDown,
    }),
    [clusterId, tabStop, selectedId, keepInView, onKeyDown],
  );

  return (
    <>
      <div
        ref={wrapper}
        className={styles.wrapper}
        style={{ '--topology-node-w': `${NODE_W}px`, '--topology-node-h': `${boxH}px` } as CSSProperties}
        role="group"
        aria-label="Cluster topology"
        aria-describedby={keysId}
      >
        <CanvasContext.Provider value={value}>
          <ReactFlow
            nodes={placed.nodes}
            edges={edges}
            nodeTypes={nodeTypes}
            edgeTypes={edgeTypes}
            colorMode={colorMode}
            // React Flow's own floor is 0.5, below which a wide topology could not be fitted at all.
            minZoom={0.1}
            nodesDraggable={false}
            nodesConnectable={false}
            nodesFocusable={false}
            edgesFocusable={false}
            elementsSelectable={false}
            disableKeyboardA11y
            // A box's click (a mouse press, or Enter on its button) reaches here. Without a handler React Flow gives
            // its node wrapper `pointer-events: none`, which the button inherits. A keyboard click has no detail.
            onNodeClick={(event, node) => {
              if (node.type === 'box') onSelect(node.id, event.detail === 0);
            }}
            onPaneClick={() => {
              if (selectedId) onSelect(null, false);
            }}
            onMoveStart={(event) => {
              if (event) operatorMoved.current = true;
            }}
            panOnScroll
            zoomOnScroll
            proOptions={proOptions}
          >
            <Background variant={BackgroundVariant.Dots} gap={20} />
            {roomy && (graph.nodes.length > MINIMAP_FROM || cropped) ? (
              <MiniMap
                style={{ width: 160, height: 104 }}
                pannable
                zoomable
                className={styles.minimap}
                ariaLabel="Overview of the topology"
                bgColor="transparent"
              />
            ) : null}
          </ReactFlow>
        </CanvasContext.Provider>
        <ViewControls
          fit={FIT_ALL}
          subject="topology"
          onViewChange={(change) => {
            operatorMoved.current = change === 'zoom';
          }}
        />
      </div>
      <VisuallyHidden id={keysId}>
        Arrow keys move between nodes, Home and End go to the first and the last, Enter chooses one and opens its panel,
        and Escape closes the panel and keeps focus on the node.
      </VisuallyHidden>
      {cropped ? (
        <Text size="xs" c="dimmed" className={styles.cropped}>
          Shown at reading size: the diagram is larger than this frame. Drag to move around, use the overview map, or
          press Fit to see all of it. The table lists every node.
        </Text>
      ) : null}
      {placed.dense ? <ReducedDetail count={graph.nodes.length} onShowTable={onShowTable} /> : null}
      <Legend graph={graph} />
      <VisuallyHidden role="status">{seen.message}</VisuallyHidden>
      <VisuallyHidden>
        <ul aria-label="Links between nodes">
          {graph.edges.map((e) => (
            <li key={e.id}>{edgeSentence(graph, e)}</li>
          ))}
        </ul>
      </VisuallyHidden>
    </>
  );
}

/** The topology as boxes and arrows. Purely presentational: the graph in, the chosen node and its choices out. */
export function TopologyCanvas({
  graph,
  clusterId,
  selectedId,
  onSelect,
  onShowTable,
  handle,
}: Readonly<{
  graph: TopologyGraph;
  clusterId: string;
  /** The node chosen, whose box is marked. */
  selectedId: string | null;
  /** A box was chosen (a node's id), or the choice was cleared (null); `viaKeyboard` says how. */
  onSelect: (nodeId: string | null, viaKeyboard: boolean) => void;
  /** The "Show as table" action of the reduced-boxes notice. */
  onShowTable: () => void;
  handle?: Ref<CanvasHandle>;
}>) {
  return (
    <div>
      <ReactFlowProvider>
        <Flow
          graph={graph}
          clusterId={clusterId}
          selectedId={selectedId}
          onSelect={onSelect}
          onShowTable={onShowTable}
          handle={handle}
        />
      </ReactFlowProvider>
    </div>
  );
}
