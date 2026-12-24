import { createContext, memo, useContext, useEffect, useMemo, useRef, useState } from 'react';
import {
  Background,
  Handle,
  Position,
  ReactFlow,
  ReactFlowProvider,
  useReactFlow,
  useViewportStore,
  type NodeProps,
} from '@xyflow/react';
import { useComputedColorScheme } from '@mantine/core';

import { ErrorState } from '../../../ui/ErrorState.tsx';
import { LoadingState } from '../../../ui/LoadingState.tsx';
import { runLayout } from '../../../ui/graph/elk.ts';
import { ViewControls } from '../../../ui/graph/ViewControls.tsx';
import { MiddleTruncate } from '../../../ui/table/index.ts';
import type { DependencyThing, DependencyView } from './api.ts';
import classes from './Dependencies.module.css';
import { placesOf, signatureOf, SIZE, toElk, toReactFlow, type Places, type ThingData } from './layout.ts';
import { keyOf, shownName } from './names.ts';

const FIT = { padding: '4%', maxZoom: 1, minZoom: 0.5 } as const;

/** Above this many things only what is on screen is drawn. */
const DENSE = 80;

const OpenContext = createContext<(key: string) => void>(() => {});

const ThingNode = memo(function ThingNode({ data }: NodeProps) {
  const { thing, what, selected, dimmed } = data as ThingData;
  const open = useContext(OpenContext);
  return (
    <button
      type="button"
      className={classes.thing}
      data-type={thing.type}
      data-start={thing.start || undefined}
      data-dimmed={dimmed || undefined}
      aria-pressed={selected}
      onClick={() => open(keyOf(thing))}
    >
      <Handle type="target" position={Position.Left} className={classes.handle} isConnectable={false} />
      <span className={classes.what}>{thing.start ? `${what}, the start` : what}</span>
      <span className={classes.name}>
        <MiddleTruncate text={shownName(thing)} />
      </span>
      <Handle type="source" position={Position.Right} className={classes.handle} isConnectable={false} />
    </button>
  );
});

const ClusterFrame = memo(function ClusterFrame({ data }: NodeProps) {
  return <div className={classes.frame}>{(data as { name: string }).name}</div>;
});

const nodeTypes = { thing: ThingNode, cluster: ClusterFrame };

/** Fits what was laid out, once for each layout: opening something keeps the reader's own pan and zoom. */
function FitOnLayout({ signature }: Readonly<{ signature: string }>) {
  const flow = useReactFlow();
  useEffect(() => {
    if (!signature) return;
    const frame = requestAnimationFrame(() => void flow.fitView({ ...FIT, duration: 0 }));
    return () => cancelAnimationFrame(frame);
  }, [flow, signature]);
  return null;
}

/** Keeps the open thing in sight when it was opened from elsewhere, or when the pane beside the diagram takes its place. */
function ShowOpen({ id }: Readonly<{ id: string | undefined }>) {
  const flow = useReactFlow();
  const width = useViewportStore((s) => s.width);
  const height = useViewportStore((s) => s.height);
  useEffect(() => {
    if (!id) return;
    const frame = requestAnimationFrame(() => {
      const node = flow.getInternalNode(id);
      if (!node) return;
      const { x, y, zoom } = flow.getViewport();
      const at = node.internals.positionAbsolute;
      const [w, h] = [SIZE.width, SIZE.height];
      const inside =
        at.x * zoom + x >= 0 &&
        at.y * zoom + y >= 0 &&
        (at.x + w) * zoom + x <= width &&
        (at.y + h) * zoom + y <= height;
      if (!inside) void flow.setCenter(at.x + w / 2, at.y + h / 2, { zoom, duration: 0 });
    });
    return () => cancelAnimationFrame(frame);
  }, [flow, id, width, height]);
  return null;
}

/** The answer as a diagram: messages flow from left to right, each cluster in its own frame. */
export function DependencyDiagram({
  view,
  open,
  whatOf,
  onOpen,
}: Readonly<{
  view: DependencyView;
  whatOf: (t: DependencyThing) => string;
  open: string | undefined;
  onOpen: (key: string | undefined) => void;
}>) {
  const colorMode = useComputedColorScheme('dark', { getInitialValueInEffect: false });
  const signature = signatureOf(view);
  const latest = useRef(view);
  latest.current = view;
  const [laid, setLaid] = useState<{ signature: string; places: Places }>({ signature: '', places: {} });
  const [error, setError] = useState<Error | null>(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setError(null);
    runLayout(toElk(latest.current)).then(
      (done) => !cancelled && setLaid({ signature, places: placesOf(done) }),
      (e: Error) => !cancelled && setError(e),
    );
    return () => {
      cancelled = true;
    };
  }, [signature, attempt]);

  // The numbers belong to one answer, so places of another would put a name where something else stood.
  const ready = laid.signature === signature;
  const model = useMemo(
    () => (ready ? toReactFlow(view, laid.places, open, whatOf) : { nodes: [], edges: [] }),
    [ready, view, laid.places, open, whatOf],
  );

  if (error) return <ErrorState error={error} onRetry={() => setAttempt((n) => n + 1)} />;
  return (
    <section className={classes.canvas} aria-label="Dependency diagram">
      {ready ? null : (
        <div className={classes.overlay}>
          <LoadingState label="Laying out the diagram" />
        </div>
      )}
      <OpenContext.Provider value={onOpen}>
        <ReactFlowProvider>
          <ReactFlow
            nodes={model.nodes}
            edges={model.edges}
            nodeTypes={nodeTypes}
            forceColorMode={colorMode}
            minZoom={0.15}
            maxZoom={1.6}
            nodesDraggable={false}
            nodesConnectable={false}
            nodesFocusable={false}
            edgesFocusable={false}
            elementsSelectable={false}
            onlyRenderVisibleElements={view.things.length > DENSE}
            onPaneClick={() => onOpen(undefined)}
            proOptions={{ hideAttribution: true }}
          >
            <Background gap={24} />
            <FitOnLayout signature={laid.signature} />
            <ShowOpen id={model.nodes.find((n) => n.data.selected)?.id} />
          </ReactFlow>
          <ViewControls fit={FIT} />
        </ReactFlowProvider>
      </OpenContext.Provider>
    </section>
  );
}
