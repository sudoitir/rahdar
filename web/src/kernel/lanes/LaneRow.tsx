import type { ReactNode } from 'react';

import { Lane, LaneAxis, type LaneReading } from '../../ui/lane/Lane.tsx';
import classes from './LaneRows.module.css';
import { count, laneWords, type DrainClock } from './readings.ts';
import { RowName } from './RowName.tsx';
import { Signed } from './Signed.tsx';

const WITH_ROADS = { width: 136, height: 14, road: 20, cut: 3 };
const CHANNEL = { width: 104, height: 14, road: 0, cut: 0 };

/** The name of a list of lanes, on the line of its columns and of the scale its lanes are drawn on. */
export function LaneListHead({
  title,
  roads = true,
  state = true,
  rows = true,
}: Readonly<{
  title: ReactNode;
  roads?: boolean;
  state?: boolean;
  /** `false` leaves the columns out: names over nothing read as a list that failed to load. */
  rows?: boolean;
}>) {
  if (!rows) return <div className={classes.head}>{title}</div>;
  return (
    <div className={`${classes.row} ${classes.head}`}>
      {title}
      <span className={classes.axis}>
        <LaneAxis road={roads ? WITH_ROADS.road : 0} />
      </span>
      <span className={classes.number}>Waiting</span>
      {state ? <span>State</span> : null}
    </div>
  );
}

/** One subscription as a row: its name, its lane, what waits, how it stands, and what else there is to say. */
export function LaneRow({
  name,
  place,
  beside,
  to,
  search,
  reading,
  sign,
  clock,
  roads = true,
}: Readonly<{
  name: string;
  /** The cluster it is on, for a list that spans clusters. */
  place?: string;
  /** What it reads, dimmed after the name while there is room. */
  beside?: string;
  to: string;
  search?: Record<string, string>;
  reading: LaneReading;
  sign?: string;
  clock?: DrainClock;
  /** `false` draws the channel alone, where the rates were not asked for. */
  roads?: boolean;
}>) {
  return (
    <li className={classes.row} data-tone={reading.tone}>
      <RowName name={name} to={to} search={search} place={place} beside={beside} />
      <Lane reading={reading} label={laneWords(reading, { rates: roads })} geometry={roads ? WITH_ROADS : CHANNEL} />
      <span className={classes.number}>
        {reading.waiting === null ? 'Unavailable' : <Signed sign={sign}>{count(reading.waiting)}</Signed>}
      </span>
      <span className={classes.clock} data-loud={clock?.loud ?? false}>
        {clock?.words}
      </span>
    </li>
  );
}
