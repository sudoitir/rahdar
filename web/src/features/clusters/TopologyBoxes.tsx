import { useContext, type FocusEvent } from 'react';
import { Handle, Position, type NodeProps } from '@xyflow/react';

import { useSlot } from '../../kernel/slots.ts';
import { CanvasContext } from './canvasContext.ts';
import { toneWords } from './graphFacts.ts';
import type { BoxData, FrameData } from './layout.ts';
import { MeasureRow } from './Measures.tsx';
import styles from './TopologyCanvas.module.css';

/** Whether focus arrived by keyboard: a pointer press focuses the box too, but the box is already in view. */
function isKeyboardFocus(event: FocusEvent<HTMLElement>): boolean {
  try {
    return event.currentTarget.matches(':focus-visible');
  } catch {
    return true;
  }
}

/** What the enabled features mark on a box (`topology.node.marks`), such as a firing alert. */
function NodeMarks({ nodeIds }: Readonly<{ nodeIds: string[] }>) {
  const { clusterId } = useContext(CanvasContext);
  const marks = useSlot('topology.node.marks');
  if (nodeIds.length === 0) return null;
  return (
    <>
      {marks.map(({ id, Component }) => (
        <Component key={id} clusterId={clusterId} nodeIds={nodeIds} />
      ))}
    </>
  );
}

/** A frame around the nodes of one group: its label, and its words. */
export function FrameNode({ data }: NodeProps) {
  const { group } = data as FrameData;
  const words = group.words ?? (group.tone === 'ok' ? null : toneWords(group.tone));
  const noMajority = group.quorum?.majority === false && !/majority/i.test(words ?? '');
  return (
    <div className={styles.frame} data-tone={group.tone} data-kind={group.kind}>
      <span className={styles.frameLabel}>{group.label}</span>
      {words ? <span className={styles.frameWords}>{words}</span> : null}
      {noMajority ? (
        <span className={styles.frameWords}>No majority{group.quorum?.reason ? `: ${group.quorum.reason}` : ''}</span>
      ) : null}
    </div>
  );
}

function BoxLines({ d }: Readonly<{ d: BoxData }>) {
  const { node } = d;
  const role = [node.role, ...d.groups].join(' · ');
  // The spaces keep the box's accessible name, which is made of its text, readable as words in every environment.
  return (
    <>
      <span className={styles.head}>
        <span className={styles.name}>{node.name}</span>
        <NodeMarks nodeIds={node.endpointIds} />
      </span>{' '}
      <span className={styles.line}>
        <span className={styles.mark} data-kind={node.mark ?? 'none'} aria-hidden="true" />
        <span className={styles.state} data-tone={node.tone}>
          {node.state}
        </span>
      </span>{' '}
      <span className={styles.line}>{role}</span>{' '}
      {d.dense ? null : (
        <>
          <span className={styles.detail}>{node.reason}</span>{' '}
          <span className={styles.measures}>
            {node.measures.slice(0, 3).map((m) => (
              <MeasureRow key={m.key} measure={m} />
            ))}
          </span>
        </>
      )}
    </>
  );
}

const SIDES = [
  ['l', Position.Left],
  ['r', Position.Right],
  ['t', Position.Top],
  ['b', Position.Bottom],
] as const;

/** One node's box: a button, so it is a control, with a handle on each side for the edges that join it. */
export function BoxNode({ id, data }: NodeProps) {
  const d = data as BoxData;
  const { tabStop, selectedId, register, focus } = useContext(CanvasContext);
  const selected = selectedId === id;
  return (
    <>
      {SIDES.flatMap(([side, position]) => [
        <Handle
          key={`${side}-s`}
          id={side}
          type="source"
          position={position}
          className={styles.handle}
          isConnectable={false}
        />,
        <Handle
          key={`${side}-t`}
          id={side}
          type="target"
          position={position}
          className={styles.handle}
          isConnectable={false}
        />,
      ])}
      <button
        ref={(el) => register(id, el)}
        type="button"
        className={styles.node}
        data-mark={d.node.mark ?? undefined}
        data-tone={d.node.tone}
        data-kind={d.node.kind}
        data-selected={selected || undefined}
        tabIndex={tabStop === id ? 0 : -1}
        aria-pressed={selected}
        title={d.sentence}
        onFocus={(event) => focus(id, isKeyboardFocus(event))}
      >
        <BoxLines d={d} />
      </button>
    </>
  );
}
