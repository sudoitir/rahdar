import { Link } from '@tanstack/react-router';

import { WideLane } from '../../ui/lane/Lane.tsx';
import { NodeGlyph } from '../../ui/lane/NodeGlyph.tsx';
import { Beside } from './Beside.tsx';
import classes from './LaneRows.module.css';
import { TABLE_ROAD } from './LaneTable.tsx';
import table from './LaneTable.module.css';
import { count, laneWords, rate } from './readings.ts';
import { Signed } from './Signed.tsx';
import { stateOf, whereOf, type Trouble } from './trouble.ts';

const signFor = (t: Trouble) => (t.lane?.estimate ? '≈' : undefined);

/** A rate of a lane; empty where the system reports none, which the road says with its dots. */
const rateOf = (value: number | null) => (value === null ? '' : rate(value));

const waitingOf = (t: Trouble) =>
  t.lane!.waiting === null ? 'Unavailable' : <Signed sign={signFor(t)}>{count(t.lane!.waiting)}</Signed>;

/** What else needs the operator, a row each on the page's own tracks: its name, its lane, and what is wrong in words. */
export function TroubleRows({ items }: Readonly<{ items: readonly Trouble[] }>) {
  return (
    <ul className={classes.rows}>
      {items.map((t) =>
        t.lane ? (
          <li key={t.key} className={table.row} data-tone={t.tone}>
            <NodeName t={t} beside={whereOf(t)} />
            <span className={table.rate} data-in>
              {rateOf(t.lane.reading.arriving)}
            </span>
            <div className={table.lane}>
              <WideLane height={16} road={TABLE_ROAD} reading={t.lane.reading} label={laneWords(t.lane.reading)} />
            </div>
            <span className={table.rate} data-out>
              {rateOf(t.lane.reading.leaving)}
            </span>
            <span className={table.waiting}>{waitingOf(t)}</span>
            <span
              className={table.state}
              title={[t.fact, t.rules !== t.fact && t.rules].filter(Boolean).join(', ') || undefined}
            >
              {stateOf(t)}
            </span>
          </li>
        ) : (
          <li key={t.key} className={table.row} data-tone={t.tone}>
            <NodeName t={t} beside={whereOf(t)} />
            <span className={`${table.state} ${table.said}`}>{[t.fact, t.place].filter(Boolean).join(', ')}</span>
          </li>
        ),
      )}
    </ul>
  );
}

function NodeName({ t, beside }: Readonly<{ t: Trouble; beside?: string }>) {
  return (
    <span className={classes.name} title={beside && `${t.name} ${beside}`}>
      {t.silent ? <NodeGlyph state="silent" /> : null}
      <Link to={t.to} search={t.search as never} className={classes.link}>
        {t.name}
      </Link>
      <Beside words={beside} />
    </span>
  );
}

/** The same beside a lane that already draws them: the name with its figure, and under it what is wrong. */
export function TroubleNotes({ items }: Readonly<{ items: readonly Trouble[] }>) {
  return (
    <ul className={classes.rows}>
      {items.map((t) => (
        <li key={t.key} className={`${classes.row} ${classes.stacked}`} data-tone={t.tone}>
          <NodeName t={t} beside={t.on && `on ${t.on}`} />
          <span className={classes.number}>{t.lane ? waitingOf(t) : ''}</span>
          <span className={`${classes.clock} ${classes.second}`} title={t.fact || undefined}>
            {t.lane ? (t.lane.clock?.words ?? t.fact) : t.fact}
            {t.lane?.clock && t.fact ? <span className={classes.dim}>{t.fact}</span> : null}
          </span>
        </li>
      ))}
    </ul>
  );
}
