import { useState } from 'react';
import { Button } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { Link } from '@tanstack/react-router';

import { nameOf, subscriptionRef } from '../../kernel/api/resourceId.ts';
import { count, laneWords, signed, signOf } from '../../kernel/lanes/readings.ts';
import { Lane, LaneAxis, type LaneReading } from '../../ui/lane/Lane.tsx';
import { useSubscriptionsOf, type SubscriptionView } from '../resources/index.ts';
import classes from './Records.module.css';

/** A topic read by more groups than this shows the ones furthest behind and says how many it leaves out. */
const SHOWN = 6;
/** In a window this low, such as one at 200% zoom, the records need the room more. */
const LOW = '(max-height: 35rem)';
const SHOWN_LOW = 2;

const behind = (g: SubscriptionView) => g.backlog.value ?? 0;
const alone = (g: SubscriptionView) => g.totalConsumerCount === 0 && behind(g) > 0;

/**
 * Who reads the topic: every group as a small lane, the ones nobody reads for first; the one the page is of is marked.
 * The line over them has the scale, once, and the way to the groups left out.
 */
export function TopicGroups({
  clusterId,
  topicId,
  currentId,
}: Readonly<{ clusterId: string; topicId: string; currentId: string }>) {
  const topic = nameOf(topicId);
  const { data, isError, refetch } = useSubscriptionsOf(clusterId, topicId);
  const [all, setAll] = useState(false);
  const shown = useMediaQuery(LOW) ? SHOWN_LOW : SHOWN;
  const failed = isError ? (
    <p className={classes.dim} role="status">
      {data ? 'The groups could not be refreshed.' : `The groups of ${topic} could not be read.`}{' '}
      <Button size="compact-xs" variant="default" onClick={() => void refetch()}>
        Retry
      </Button>
    </p>
  ) : null;
  const groups = [...(data ?? [])].sort((a, b) => Number(alone(b)) - Number(alone(a)) || behind(b) - behind(a));
  if (groups.length === 0) return failed;
  // The group the page is of is always among the ones shown.
  const first = groups.filter((g, i) => i < shown || g.id === currentId);
  const left = groups.length - first.length;
  return (
    <section aria-label={`Groups on ${topic}`}>
      <div className={classes.scale}>
        <div>
          {left > 0 ? (
            <Button size="compact-xs" variant="default" onClick={() => setAll((on) => !on)}>
              {all ? 'Fewer groups' : `${left} more ${left === 1 ? 'group' : 'groups'}`}
            </Button>
          ) : null}
          <LaneAxis road={0} />
        </div>
      </div>
      <ul className={classes.groups}>
        {(all ? groups : first).map((g) => {
          const reading: LaneReading = {
            waiting: g.backlog.value ?? null,
            arriving: null,
            leaving: null,
            exit: g.totalConsumerCount === 0 ? 'cut' : 'open',
            tone: alone(g) ? 'warning' : 'quiet',
          };
          const members = g.totalConsumerCount;
          return (
            <li key={g.id} data-tone={reading.tone} data-current={g.id === currentId || undefined}>
              <Link
                to={`/clusters/${clusterId}/subscriptions/${encodeURIComponent(subscriptionRef(g))}/messages`}
                search={(prev: Record<string, unknown>) => prev as never}
                resetScroll={false}
                aria-current={g.id === currentId || undefined}
                className={classes.group}
              >
                {g.name}
              </Link>
              <Lane
                reading={reading}
                label={laneWords(reading, { rates: false })}
                geometry={{ width: 72, height: 14, road: 0, cut: 0 }}
              />
              <span className={classes.behind} title={g.backlog.reason ?? undefined}>
                {reading.waiting === null
                  ? 'Unknown'
                  : signed(signOf({ estimate: g.backlog.accuracy === 'ESTIMATE' }), count(reading.waiting))}
              </span>
              <span className={classes.readers}>
                {members === 0 ? 'No members' : `${members} ${members === 1 ? 'member' : 'members'}`}
              </span>
            </li>
          );
        })}
      </ul>
      {failed}
    </section>
  );
}
