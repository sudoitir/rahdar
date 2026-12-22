import type { ReactNode } from 'react';

import { LaneAxis } from '../../ui/lane/Lane.tsx';
import table from './LaneTable.module.css';

/** The road of every lane on the shared tracks; the axis starts and ends where their channels do. */
export const TABLE_ROAD = 48;

/** The names of the shared tracks, with the scale over (or under) the channels it belongs to. */
export function LaneTableHead({ title, last }: Readonly<{ title?: ReactNode; last: string }>) {
  return (
    <div className={`${table.row} ${table.head}`}>
      {title ?? <span />}
      <span className={table.rate} data-in>
        In /s
      </span>
      <div className={table.lane}>
        <LaneAxis road={TABLE_ROAD} />
      </div>
      <span className={table.rate} data-out>
        Out /s
      </span>
      <span className={table.waiting}>Waiting</span>
      <span className={table.state}>{last}</span>
    </div>
  );
}
