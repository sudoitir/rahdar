import { Link } from '@tanstack/react-router';

import { NodeGlyph } from '../../ui/lane/NodeGlyph.tsx';
import { absoluteLabel, clockLabel, serverNow } from '../time/time.ts';
import { zoneSuffix } from '../time/timezone.ts';
import type { Happening } from './happenings.ts';
import classes from './Happenings.module.css';

const DIAMOND = 'M6 1.5L10.5 6L6 10.5L1.5 6Z';
const MARKS = { alert: 'M6 1L11.5 10.5H0.5Z', event: DIAMOND, change: DIAMOND };

/** The system did something: a filled mark. A person did: a hollow one. A node fell silent: the node itself. */
function Mark({ h }: Readonly<{ h: Happening }>) {
  if (h.kind === 'outage') return <NodeGlyph state="silent" />;
  return (
    <svg
      width={12}
      height={12}
      viewBox="0 0 12 12"
      className={classes.mark}
      data-kind={h.kind}
      data-tone={h.tone}
      aria-hidden
    >
      <path d={MARKS[h.kind]} />
    </svg>
  );
}

/** The name of the list, and the zone its times are in. */
export function HappeningsHead({ id }: Readonly<{ id: string }>) {
  return (
    <div className={classes.head}>
      <h2 id={id}>What happened</h2>
      <span>{zoneSuffix(serverNow())}</span>
    </div>
  );
}

/** "14:05" today, "18 Dec" before it; the whole instant is its title. */
function shortTime(at: number): string {
  const label = clockLabel(at);
  if (label.length <= 8) return label.slice(0, 5);
  const [, month, day] = label.slice(0, 10).split('-').map(Number);
  return `${day} ${MONTHS[month - 1]}`;
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** What happened, newest first: alerts, silent nodes and people's changes on one line of time. */
export function Happenings({
  items,
  complete = true,
}: Readonly<{
  items: readonly Happening[];
  /** False when part of it could not be read: an empty list is then no answer, and the page says what is missing. */
  complete?: boolean;
}>) {
  if (items.length === 0) return complete ? <p className={classes.none}>Nothing has changed.</p> : null;
  return (
    <ul className={classes.list}>
      {items.map((h) => (
        <li key={h.id}>
          <time dateTime={new Date(h.at).toISOString()} title={absoluteLabel(h.at)}>
            {shortTime(h.at)}
          </time>
          <Mark h={h} />
          <span className={classes.what}>
            <Link to={h.to} search={h.search as never} className={classes.link}>
              {h.subject}
            </Link>
            {h.what ? (
              <>
                {' '}
                <span data-tone={h.kind === 'change' || h.kind === 'event' ? undefined : h.tone}>{h.what}</span>
              </>
            ) : null}
            {h.outcome ? <span data-tone={h.tone}>, {h.outcome}</span> : null}
          </span>
          <span className={classes.end}>{h.actor ?? h.clusterName}</span>
        </li>
      ))}
    </ul>
  );
}
