import { useEffect, useEffectEvent, useState } from 'react';
import { VisuallyHidden } from '@mantine/core';
import { IconClockExclamation } from '@tabler/icons-react';

import { absoluteLabel, useServerNow } from '../time/time.ts';
import timeClasses from '../time/Time.module.css';
import classes from './Request.module.css';
import { expiryMark, remainingLabel } from './words.ts';

/** What is left asks for attention in the last part of the time given, and never before the last hour. */
const NEAR_THE_END = 0.15;
const AN_HOUR = 3_600_000;

/**
 * How long there is to decide a request, counting down. It stands out only near the end. The figure ticks every second,
 * but it is not a live region, so a screen reader reads it only when it reaches it; what is announced is one polite
 * line at the marks that matter (an hour, 15, 5 and 1 minutes left, and expiry), never a tick. `onExpired` runs
 * once when the time is up, so the page can ask what became of the request.
 */
export function ExpiresIn({
  from,
  at,
  to,
  onExpired,
}: Readonly<{
  /** When the time began. */
  from: string;
  at: string;
  /** What the time is for: "decide". */
  to: string;
  onExpired?: () => void;
}>) {
  const now = useServerNow(1_000);
  const left = Date.parse(at) - now;
  const mark = expiryMark(left);
  // The mark the page opened at is read with the page; only a mark reached while it is open is announced.
  const [seen, setSeen] = useState(mark);
  const [announced, setAnnounced] = useState('');
  if (mark !== seen) {
    setSeen(mark);
    setAnnounced(mark ?? '');
  }
  const expired = left <= 0;
  const expire = useEffectEvent(() => onExpired?.());
  useEffect(() => {
    if (expired) expire();
  }, [expired]);
  const near = left < Math.min(AN_HOUR, NEAR_THE_END * (Date.parse(at) - Date.parse(from)));

  return (
    <>
      <p className={classes.left} data-near={near || undefined} title={absoluteLabel(at)}>
        {near ? <IconClockExclamation size="1em" aria-hidden /> : null}
        <time dateTime={at} className={timeClasses.figures}>
          {expired ? 'Time is up' : `${remainingLabel(left)} left to ${to}`}
        </time>
      </p>
      <VisuallyHidden aria-live="polite" aria-atomic>
        {announced}
      </VisuallyHidden>
    </>
  );
}
