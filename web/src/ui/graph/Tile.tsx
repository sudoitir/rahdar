import { memo, type KeyboardEvent, type ReactNode } from 'react';
import { VisuallyHidden } from '@mantine/core';

import type { components } from '../../kernel/api/schema.d.ts';
import { MiddleTruncate } from '../table/MiddleTruncate.tsx';
import { LoadBar } from './LoadBar.tsx';
import type { Measure } from './measureWords.ts';
import { StateGlyph } from './StateGlyph.tsx';
import { stateKindOf, stateWord } from './state.ts';
import classes from './Tile.module.css';

export type TileTier = 'full' | 'compact' | 'cell';

/**
 * One node as a button of a fixed size: its state as a glyph and in words, its name, and one load figure as a labelled
 * bar with its number. The tier sets how much it says: 'full' adds the role, 'compact' drops it from view (it stays in
 * the name a screen reader reads), 'cell' keeps the name, a word for a fault and the figure. The size never depends on
 * what the node says, so a refresh moves nothing. Which figure it shows is the caller's choice (none says so). It is
 * memoised: with the same node and stable handlers, choosing another node redraws only the two tiles that changed.
 */
export const Tile = memo(function Tile({
  node,
  tier,
  figure,
  selected,
  tabStop,
  description,
  tag,
  renderMarks,
  onSelect,
  onKeyDown,
  onFocus,
  register,
}: Readonly<{
  node: components['schemas']['TopologyNode'];
  tier: TileTier;
  /** The load figure the tile states, or null when the node has none. */
  figure: Measure | null;
  selected: boolean;
  /** Whether this is the one tile in the diagram that Tab reaches. */
  tabStop: boolean;
  /** The sentence that names the tile, shown as its title. */
  description?: string;
  /** A short quiet word beside the name, such as the version of a node an upgrade has not reached yet. */
  tag?: string | null;
  /** What features add beside the name, such as a firing alert. */
  renderMarks?: (node: components['schemas']['TopologyNode']) => ReactNode;
  onSelect: (nodeId: string, viaKeyboard: boolean) => void;
  onKeyDown?: (nodeId: string, event: KeyboardEvent<HTMLButtonElement>) => void;
  onFocus?: (nodeId: string) => void;
  /** Hands the parent the button of a node, and takes it back when the tile goes. */
  register?: (nodeId: string, element: HTMLButtonElement | null) => void;
}>) {
  const kind = stateKindOf(node);
  // The port is the panel's and the table's: the tile names the host, which is what tells nodes apart.
  const shown = node.name.replace(/:\d+$/, '');
  // A cell names every state in words except serving, which its glyph and the group's count say.
  const named = kind !== 'live';
  const notRead = figure !== null && figure.value == null && (kind === 'down' || kind === 'unknown');
  const role =
    tier === 'full' ? <span className={classes.role}>{node.role}</span> : <VisuallyHidden>{node.role}</VisuallyHidden>;
  return (
    <button
      ref={(element) => register?.(node.id, element)}
      type="button"
      className={classes.tile}
      data-tier={tier}
      data-tone={node.tone}
      data-kind={kind}
      data-selected={selected || undefined}
      aria-pressed={selected}
      tabIndex={tabStop ? 0 : -1}
      title={description}
      onClick={(event) => onSelect(node.id, event.detail === 0)}
      onKeyDown={(event) => onKeyDown?.(node.id, event)}
      onFocus={() => onFocus?.(node.id)}
    >
      <span className={classes.head}>
        <StateGlyph kind={kind} scale={tier === 'cell' ? 'sm' : 'md'} />
        {shown === node.name ? (
          <span className={classes.name}>
            <MiddleTruncate text={node.name} />
          </span>
        ) : (
          <>
            <span className={classes.name} aria-hidden="true">
              <MiddleTruncate text={shown} />
            </span>
            <VisuallyHidden>{node.name}</VisuallyHidden>
          </>
        )}
        {tag ? <span className={classes.tag}>{tag}</span> : null}
        {tier === 'cell' && named ? (
          <span className={classes.word} data-tone={node.tone} data-kind={kind} aria-hidden="true">
            {stateWord(kind)}
          </span>
        ) : null}
        {tier === 'cell' ? renderMarks?.(node) : null}
      </span>{' '}
      {tier === 'cell' ? (
        <VisuallyHidden>
          {node.state} {node.role}
        </VisuallyHidden>
      ) : (
        <>
          <span className={classes.stateLine}>
            <span className={classes.state} data-tone={node.tone}>
              {node.state}
            </span>
            {renderMarks?.(node)}
          </span>{' '}
          {role}
        </>
      )}{' '}
      {notRead ? (
        <span className={classes.none} title={figure.reason ?? undefined}>
          {kind === 'down' ? 'Not read: not reached' : 'Not read: no answer yet'}
        </span>
      ) : figure ? (
        <LoadBar measure={figure} variant={tier === 'cell' ? 'cell' : 'tile'} />
      ) : (
        <span className={classes.none}>{tier === 'cell' ? 'No figures' : 'No load figures reported'}</span>
      )}
    </button>
  );
});
