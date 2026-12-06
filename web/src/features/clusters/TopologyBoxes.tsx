import { useContext, type FocusEvent } from 'react';
import { Handle, Position, type NodeProps } from '@xyflow/react';

import { useSlot } from '../../kernel/slots.ts';
import type { GraphGroup } from './api.ts';
import { CanvasContext } from './canvasContext.ts';
import { toneWords } from './graphFacts.ts';
import { DENSE_NODE_H, type BandData, type BoxData, type FrameData } from './layout.ts';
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

/** What a frame says under its label: the group's own words, else its tone when it is not ok. */
function frameWords(group: GraphGroup): string | null {
  // A quorum's words, leader and majority are the band's; its frame, where controllers are placed, only names them.
  if (group.kind === 'quorum') return null;
  if (group.words) return group.words;
  return group.tone === 'ok' ? null : toneWords(group.tone);
}

/** A frame around the nodes of one group: its label, and its words. */
export function FrameNode({ data }: NodeProps) {
  const { group } = data as FrameData;
  const words = frameWords(group);
  return (
    <div className={styles.frame} data-tone={group.tone} data-kind={group.kind}>
      <span className={styles.frameLabel} title={group.label}>
        {group.label}
      </span>
      {words ? (
        <span className={styles.frameWords} title={words}>
          {words}
        </span>
      ) : null}
    </div>
  );
}

/** A controller quorum: whether it has a majority, who leads it, why when it cannot be read, and each voter's lag. */
export function QuorumNode({ data }: NodeProps) {
  const { group, voters } = data as BandData;
  const quorum = group.quorum;
  let majority = 'Majority not reported';
  if (quorum?.majority === true) majority = 'Majority: yes';
  else if (quorum?.majority === false) majority = 'No majority';
  const leader = quorum?.leader ? `Leader ${quorum.leader}` : 'No leader';
  return (
    <div className={styles.band} data-tone={group.tone}>
      <span className={styles.bandHead}>
        <span className={styles.frameLabel}>{group.label}</span>
        <span className={styles.bandFacts}>{leader}</span>
        <span className={styles.bandFacts} data-tone={quorum?.majority === false ? 'danger' : undefined}>
          {majority}
        </span>
      </span>
      {quorum?.reason ? <span className={styles.frameWords}>{quorum.reason}</span> : null}
      <ul className={styles.voters} aria-label={`${group.label} voters`}>
        {voters.map((v) => (
          <li key={v.id} className={styles.voter}>
            <span className={styles.voterName}>{v.name}</span>
            <span className={styles.voterLag}>
              {v.leader ? 'leader, ' : ''}
              {v.lag}
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}

function BoxLines({ d }: Readonly<{ d: BoxData }>) {
  const { node } = d;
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
      <span className={styles.line}>{node.role}</span>{' '}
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
  const { tabStop, selectedId, register, focus, keyDown } = useContext(CanvasContext);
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
        // A compact box (an outside broker, or every box of a dense graph) takes the height layout.ts reserved for it;
        // the canvas-wide height is a full box's, which overflowed the frame of the brokers outside the cluster.
        style={d.dense ? { blockSize: DENSE_NODE_H } : undefined}
        data-mark={d.node.mark ?? undefined}
        data-tone={d.node.tone}
        data-kind={d.node.kind}
        data-selected={selected || undefined}
        tabIndex={tabStop === id ? 0 : -1}
        aria-pressed={selected}
        title={d.sentence}
        onFocus={(event) => focus(id, isKeyboardFocus(event))}
        onKeyDown={(event) => keyDown(id, event)}
      >
        <BoxLines d={d} />
      </button>
    </>
  );
}
