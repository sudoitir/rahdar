import type { FocusEventHandler, KeyboardEventHandler, ReactNode, Ref } from 'react';
import { VisuallyHidden } from '@mantine/core';

import type { components } from '../../kernel/api/schema.d.ts';
import { LoadBar } from './LoadBar.tsx';
import type { Measure } from './measureWords.ts';
import { StateGlyph } from './StateGlyph.tsx';
import { STATE_SHORT, stateKindOf } from './state.ts';
import classes from './Tile.module.css';

export type TileTier = 'full' | 'compact' | 'cell';

/**
 * One node as a button of a fixed size: its state as a glyph and in words, its name, and one load figure as a labelled
 * bar with its number. The tier sets how much it says: 'full' adds the role, 'compact' drops it from view (it stays in
 * the name a screen reader reads), 'cell' keeps the name, a word for a fault and the figure. The size never depends on
 * what the node says, so a refresh moves nothing. Which figure it shows is the caller's choice (none says so).
 */
export function Tile({
  node,
  tier,
  figure,
  selected,
  tabStop,
  description,
  marks,
  onSelect,
  onKeyDown,
  onFocus,
  buttonRef,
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
  /** What features add beside the name, such as a firing alert. */
  marks?: ReactNode;
  onSelect: (nodeId: string, viaKeyboard: boolean) => void;
  onKeyDown?: KeyboardEventHandler<HTMLButtonElement>;
  onFocus?: FocusEventHandler<HTMLButtonElement>;
  buttonRef?: Ref<HTMLButtonElement>;
}>) {
  const kind = stateKindOf(node);
  const quiet = kind === 'live' || kind === 'standby';
  const role =
    tier === 'full' ? <span className={classes.role}>{node.role}</span> : <VisuallyHidden>{node.role}</VisuallyHidden>;
  return (
    <button
      ref={buttonRef}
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
      onKeyDown={onKeyDown}
      onFocus={onFocus}
    >
      <span className={classes.head}>
        <StateGlyph kind={kind} scale={tier === 'cell' ? 'sm' : 'md'} />
        <span className={classes.name}>{node.name}</span>
        {tier === 'cell' && !quiet ? (
          <span className={classes.word} data-tone={node.tone} aria-hidden="true">
            {STATE_SHORT[kind]}
          </span>
        ) : null}
        {marks}
      </span>{' '}
      {tier === 'cell' ? (
        <VisuallyHidden>{node.state}</VisuallyHidden>
      ) : (
        <span className={classes.state} data-tone={node.tone}>
          {node.state}
        </span>
      )}{' '}
      {role}{' '}
      {figure ? (
        <LoadBar measure={figure} variant={tier === 'cell' ? 'cell' : 'tile'} />
      ) : (
        <span className={classes.none}>{tier === 'cell' ? 'No figures' : 'No load figures reported'}</span>
      )}
    </button>
  );
}
