import type { ComponentProps } from 'react';

import { OwnerChip } from '../../kernel/auth/OwnerChip.tsx';
import { Lane, LaneAxis, type LaneReading } from '../../ui/lane/Lane.tsx';
import { laneWords, type DrainClock } from '../../kernel/lanes/readings.ts';
import classes from './laneCells.module.css';

/** The lane's size in a row: the same scale, shorter beside an open pane. */
export const LANE_IN_ROW = {
  wide: { width: 232, height: 14, road: 40, cut: 3 },
  narrow: { width: 168, height: 14, road: 24, cut: 3 },
} as const;

/** The scale the lanes of the column are drawn on, over their channels. */
export function LaneScale({ size }: Readonly<{ size: keyof typeof LANE_IN_ROW }>) {
  return (
    <span className={classes.scale}>
      <LaneAxis road={LANE_IN_ROW[size].road} />
    </span>
  );
}

/** The lane of a row. */
export function LaneCell({
  reading,
  size,
}: Readonly<{ reading: LaneReading | undefined; size: keyof typeof LANE_IN_ROW }>) {
  if (!reading) return null;
  return (
    <span className={classes.lane}>
      <Lane reading={reading} label={laneWords(reading)} geometry={LANE_IN_ROW[size]} />
    </span>
  );
}

/** The team that owns the row, as a link where the caller may open it. */
export function OwnerCell({ team }: Readonly<{ team: ComponentProps<typeof OwnerChip>['team'] }>) {
  return (
    <span className={classes.owner}>
      <OwnerChip team={team} />
    </span>
  );
}

/** How it stands, and when its backlog clears. Trouble takes its colour; a steady lane is dimmed. */
export function ClockCell({ clock, trouble }: Readonly<{ clock: DrainClock | undefined; trouble: boolean }>) {
  if (!clock) return null;
  return (
    <span className={classes.clock} data-loud={clock.loud} data-trouble={trouble || undefined}>
      {clock.words}
    </span>
  );
}

/** The most characters of a destination that must fit before a part of it is worth drawing. */
const USEFUL = 16;

/**
 * The name, then only what is not as usual: another destination, not durable, a node without it. None of it is wrong, so
 * all of it is dimmed, and what does not fit is left to the cell's full value and the pane.
 */
export function NameCell({
  name,
  destination,
  fleeting = false,
  missing,
}: Readonly<{ name: string; destination?: string; fleeting?: boolean; missing?: string }>) {
  return (
    <span className={classes.name}>
      <span className={classes.own}>{name}</span>
      {destination ? (
        <>
          {' '}
          <span
            className={classes.dim}
            data-shrinks
            style={{ minInlineSize: `${(Math.min(USEFUL, destination.length + 3) * 0.8).toFixed(1)}ch` }}
          >
            on {destination}
          </span>
        </>
      ) : null}
      {fleeting ? (
        <>
          {' '}
          <span className={classes.dim}>not durable</span>
        </>
      ) : null}
      {missing ? (
        <>
          {' '}
          <span className={classes.dim}>{missing}</span>
        </>
      ) : null}
    </span>
  );
}
