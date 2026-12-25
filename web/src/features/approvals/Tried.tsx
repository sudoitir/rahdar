import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { Ago } from '../../kernel/time/Ago.tsx';
import { useServerNow } from '../../kernel/time/time.ts';
import { operationPath } from '../../ui/held.ts';
import { dayLabel, saidOf, type Tried } from './tried.ts';
import classes from './Tried.module.css';

/** Fewer days than this make no shape: a bar or two say less than the sentence above them. */
const SHAPE = 7;

/** Each day as a bar: how many changes there were, and in it those that wait. */
export function Days({ days, word }: Readonly<{ days: Tried['days']; word: string }>) {
  if (days.length < SHAPE) return null;
  const most = Math.max(1, ...days.map(({ changes }) => changes));
  const held = days.reduce((sum, day) => sum + day.held, 0);
  const all = days.reduce((sum, day) => sum + day.changes, 0);
  return (
    <figure className={classes.days}>
      <div
        className={classes.bars}
        role="img"
        aria-label={`Changes a day since ${dayLabel(days[0].from)}: ${all} in all, ${held} ${word}, at most ${most} in a day.`}
      >
        {days.map((day) => (
          <span key={day.from} className={classes.bar} style={{ blockSize: `${(day.changes / most) * 100}%` }}>
            {day.held > 0 ? <span style={{ blockSize: `${(day.held / day.changes) * 100}%` }} /> : null}
          </span>
        ))}
      </div>
      <figcaption className={classes.axis} aria-hidden>
        <span>{dayLabel(days[0].from)}</span>
        <span className={classes.key}>
          <i data-held /> {word} <i /> ran at once
        </span>
        <span>Today</span>
      </figcaption>
    </figure>
  );
}

/** What a policy would have held of the latest changes, with some of them by name. */
export function TriedOn({ tried }: Readonly<{ tried: Tried }>) {
  const now = useServerNow(30_000);
  const { said, more } = saidOf(tried, now);
  return (
    <div className={classes.tried}>
      <div role="status">
        <p className={classes.said}>{said}</p>
        {more ? <p className={classes.more}>{more}</p> : null}
      </div>
      <Days days={tried.days} word="would wait" />
      {tried.examples.length > 0 ? (
        <ul className={classes.examples} aria-label="For example">
          {tried.examples.map((example) => (
            <li key={example.id}>
              <Anchor component={Link} to={operationPath(example.id)} size="sm">
                {example.summary}
              </Anchor>
              <span className={classes.quiet}>
                {example.username}, <Ago at={example.at} now={now} />
              </span>
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}
