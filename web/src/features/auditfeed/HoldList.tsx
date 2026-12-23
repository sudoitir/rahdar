import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { Ago } from '../../kernel/time/Ago.tsx';
import { operationPath } from '../../ui/held.ts';
import { holdPath, type AuditRetention, type Hold, type PendingRelease } from './api.ts';
import classes from './Holds.module.css';
import { axisOf, dayOf, keptFor, shortReason, whatText, whenText, type Axis } from './holds.ts';

/** The time one hold covers. What is past the retention stands out: only the hold keeps that. */
function Band({ hold, axis, cutoff }: Readonly<{ hold: Hold; axis: Axis; cutoff?: string | null }>) {
  const { from, to } = hold.records;
  const start = from ? axis.at(Date.parse(from)) : 0;
  const end = to ? axis.at(Date.parse(to)) : 100;
  const edge = cutoff ? axis.at(Date.parse(cutoff)) : 0;
  const width = (a: number, b: number) => `${Math.max(0, b - a)}%`;
  return (
    <div className={classes.band} aria-hidden>
      {cutoff ? <span className={classes.past} style={{ inlineSize: `${edge}%` }} /> : null}
      <span
        className={classes.span}
        data-open={to ? undefined : true}
        data-first={from ? undefined : true}
        style={{ insetInlineStart: `${start}%`, inlineSize: width(start, end) }}
      />
      {start < edge ? (
        <span
          className={classes.only}
          data-first={from ? undefined : true}
          style={{ insetInlineStart: `${start}%`, inlineSize: width(start, Math.min(end, edge)) }}
        />
      ) : null}
    </div>
  );
}

/** Two labels closer than this, in hundredths of the axis, would run into each other. */
const APART = 26;

function Scale({
  axis,
  now,
  cutoff,
  limit,
}: Readonly<{ axis: Axis; now: number; cutoff?: string | null; limit?: string }>) {
  const edge = cutoff ? axis.at(Date.parse(cutoff)) : undefined;
  const day = (ms: number) => dayOf(new Date(ms).toISOString());
  return (
    <div className={classes.scaleRow} aria-hidden>
      <span className={classes.key}>
        {limit ? (
          <>
            <span data-of="only">older than {limit}</span>
            <span data-of="span">newer</span>
          </>
        ) : null}
      </span>
      <div className={classes.scale}>
        {edge === undefined || edge > APART * 1.5 ? <span className={classes.first}>{day(axis.start)}</span> : null}
        {edge !== undefined && cutoff ? (
          <span
            className={classes.edge}
            style={{ insetInlineStart: `${edge}%` }}
            data-start={edge < APART || undefined}
          >
            {dayOf(cutoff)}
          </span>
        ) : null}
        {edge === undefined || edge < 100 - APART ? (
          <span className={classes.now} style={{ insetInlineEnd: `${100 - axis.at(now)}%` }}>
            now
          </span>
        ) : null}
      </div>
    </div>
  );
}

/** The active holds: why each is there, what it keeps and by whom, all on one time axis. */
export function ActiveHolds({
  holds,
  pending,
  now,
  retention,
}: Readonly<{
  holds: readonly Hold[];
  pending: readonly PendingRelease[];
  now: number;
  retention?: AuditRetention;
}>) {
  const cutoff = retention?.cutoff;
  const axis = axisOf(holds, now, cutoff);
  return (
    <div className={classes.list}>
      <Scale axis={axis} now={now} cutoff={cutoff} limit={retention && keptFor(retention.retention)} />
      <ul className={classes.holds} aria-label="Active legal holds">
        {holds.map((hold) => {
          const waiting = pending.find((release) => release.holdId === hold.id);
          return (
            <li key={hold.id} className={classes.hold}>
              <div className={classes.about}>
                <Anchor component={Link} to={holdPath(hold.id)} className={classes.reason}>
                  {shortReason(hold.reason)}
                </Anchor>
                <span className={classes.what}>
                  {whatText(hold.records, hold.clusterName)},{' '}
                  <span className={classes.when}>{whenText(hold.records)}</span>
                </span>
                <span className={classes.who}>
                  {hold.placedBy}, <Ago at={hold.placedAt} now={now} />
                  {waiting ? (
                    <>
                      {'. '}
                      <Anchor component={Link} to={operationPath(waiting.requestId)} inherit>
                        Release waits for a second person
                      </Anchor>
                    </>
                  ) : null}
                </span>
              </div>
              <Band hold={hold} axis={axis} cutoff={cutoff} />
            </li>
          );
        })}
      </ul>
    </div>
  );
}

/** The released holds: who ended each, when and why. */
export function ReleasedHolds({ holds, now }: Readonly<{ holds: readonly Hold[]; now: number }>) {
  return (
    <ul className={classes.holds} aria-label="Released legal holds">
      {holds.map((hold) => (
        <li key={hold.id} className={classes.hold}>
          <div className={classes.about}>
            <Anchor component={Link} to={holdPath(hold.id)} className={classes.reason}>
              {shortReason(hold.reason)}
            </Anchor>
            <span className={classes.what}>
              {whatText(hold.records, hold.clusterName)}, <span className={classes.when}>{whenText(hold.records)}</span>
            </span>
          </div>
          <div className={classes.about}>
            <span className={classes.what}>{shortReason(hold.releaseReason ?? '')}</span>
            <span className={classes.who}>
              Released by {hold.releasedBy}
              {hold.releasedAt ? (
                <>
                  , <Ago at={hold.releasedAt} now={now} />
                </>
              ) : null}
            </span>
          </div>
        </li>
      ))}
    </ul>
  );
}
