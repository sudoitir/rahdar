import type { ReactNode } from 'react';
import { VisuallyHidden } from '@mantine/core';

import { wallClockOf } from '../../kernel/time/timezone.ts';
import { formatNumber } from '../../ui/number.ts';
import { keptFor, type AuditRetention } from '../auditfeed/index.ts';
import type { Chain, Check } from './api.ts';
import { counted, STATUS_WORDS } from './checks.ts';
import classes from './Integrity.module.css';
import type { Stretch, Timeline } from './timeline.ts';

const day = (ms: number) => wallClockOf(new Date(ms)).slice(0, 10);
const place = ({ from, to }: Stretch) => ({ insetInlineStart: `${from}%`, inlineSize: `${to - from}%` });

/** One line of the picture: what it is, how much of it there is, and where it lies in time. */
function Row({ name, amount, children }: Readonly<{ name: string; amount: ReactNode; children: ReactNode }>) {
  return (
    <div className={classes.row}>
      <span className={classes.name}>
        {name}
        <span className={classes.amount}>{amount}</span>
      </span>
      <span className={classes.track}>{children}</span>
    </div>
  );
}

/** Two dates closer than this, in hundredths of the axis, would run into each other. */
const APART = 24;

function amountOf(check: Check): string {
  const { from, to } = check.entries;
  return from == null || to == null ? 'no entry' : `${formatNumber(from)} to ${formatNumber(to)}`;
}

/**
 * The trail in time, one line under the other: the records there are, those a legal hold keeps, those with an entry in the
 * chain, and how far they were checked. What lies in the shade has no entry, so nobody can say anything about it.
 */
export function TrailLine({
  line,
  chain,
  check,
  running,
  retention,
  holds,
}: Readonly<{
  line: Timeline;
  chain: Chain;
  check?: Check;
  running?: Check;
  retention?: AuditRetention;
  holds?: number;
}>) {
  const first = timeAt(line, line.unproven);
  const now = line.records?.to ?? line.chained.to;
  const limit = retention && keptFor(retention);
  const done = running ? line.running : line.checked;
  const unchecked: Stretch = done ? { from: done.to, to: line.chained.to } : line.chained;
  // Less than that is narrower than the dot it is drawn with. The words beside it still say how much it is.
  const drawsUnchecked = unchecked.to - unchecked.from > 0.5;
  const names = `${formatNumber(chain.firstEntry)} to ${formatNumber(chain.headEntry)}`;
  return (
    <figure className={classes.picture} aria-label="The audit trail in time">
      <div className={classes.rows} aria-hidden>
        <div className={classes.shades}>
          <span className={classes.shade} style={{ inlineSize: `${line.unproven}%` }} />
        </div>
        {line.records ? (
          <Row name="Audit records" amount={limit ? `kept ${limit}` : 'all kept'}>
            <span className={classes.records} style={place(line.records)} data-open={limit ? undefined : true} />
          </Row>
        ) : null}
        {holds ? (
          <Row name="Held" amount={counted(holds, 'legal hold')}>
            {line.held.map((held) => (
              <span key={held.from} className={classes.held} style={place(held)} />
            ))}
          </Row>
        ) : null}
        <Row name="Chained" amount={`entries ${names}`}>
          <span
            className={classes.chained}
            style={place(line.chained)}
            data-whole={chain.firstEntry === 1 || undefined}
          />
        </Row>
        <Row
          name={running ? 'Being checked' : 'Checked'}
          amount={check || running ? amountOf(running ?? check!) : 'not yet'}
        >
          {drawsUnchecked ? <span className={classes.unchecked} style={place(unchecked)} /> : null}
          {line.checked && check && !running ? (
            <span className={classes.checked} data-status={check.status} style={place(line.checked)} />
          ) : null}
          {line.running ? <span className={classes.running} style={place(line.running)} /> : null}
          {line.finding !== null && !running ? (
            <span className={classes.finding} style={{ insetInlineStart: `${line.finding}%` }} />
          ) : null}
        </Row>
        <div className={classes.row}>
          <span />
          <span className={classes.scale}>
            {line.unproven > APART ? <span className={classes.first}>{day(line.start)}</span> : null}
            <span
              className={classes.tick}
              style={{ insetInlineStart: `${line.unproven}%` }}
              data-start={line.unproven <= APART || undefined}
            >
              {day(first)}
            </span>
            <span className={classes.last} style={{ insetInlineEnd: `${100 - now}%` }}>
              now
            </span>
          </span>
        </div>
      </div>
      <figcaption className={classes.key} aria-hidden>
        {check && line.checked && !running ? <span data-of={check.status}>{KEY[check.status]}</span> : null}
        {running ? <span data-of="running">Checked so far</span> : null}
        {drawsUnchecked ? <span data-of="unchecked">Not checked</span> : null}
        <span data-of="shade">No entry, cannot be checked</span>
        {line.finding !== null && !running ? <span data-of="finding">First that does not match</span> : null}
      </figcaption>
      <VisuallyHidden>
        <ul>
          {retention ? <li>Audit records: {limit ? `kept ${limit}` : 'all kept'}.</li> : null}
          {holds ? <li>{counted(holds, 'legal hold')} on some of them.</li> : null}
          <li>
            Chained: entries {names}, from {day(first)}.
          </li>
          {check && !running ? (
            <li>
              Checked: entries {amountOf(check)}. {STATUS_WORDS[check.status]}.
            </li>
          ) : null}
        </ul>
      </VisuallyHidden>
    </figure>
  );
}

const KEY: Readonly<Record<Check['status'], string>> = {
  RUNNING: 'Checked so far',
  VERIFIED: 'Matches',
  VERIFIED_WITHIN_RETENTION: 'Matches',
  INCOMPLETE: 'Matches, with parts missing',
  BROKEN: 'Looked at',
  FAILED: 'Looked at',
  CANCELLED: 'Looked at',
};

const timeAt = ({ start, end }: Timeline, share: number) => start + ((end - start) * share) / 100;
