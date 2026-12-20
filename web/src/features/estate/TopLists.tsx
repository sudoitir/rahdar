import { Link } from '@tanstack/react-router';
import { Text } from '@mantine/core';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { BacklogCell } from '../../ui/BacklogCell.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { verdictWords } from './verdict.ts';
import type { EstateOverview } from './api.ts';
import classes from './Overview.module.css';
import { Panel } from './Panel.tsx';
import { count } from './figures.ts';
import { Ago } from '../../kernel/time/Ago.tsx';

/** A subscription's name, as a link to it on its own cluster. */
function SubscriptionLink({
  clusterId,
  subscriptionId,
  name,
}: Readonly<{ clusterId: string; subscriptionId: string; name: string }>) {
  return (
    <Link
      to={`/clusters/${clusterId}/subscriptions`}
      search={{ subscription: subscriptionId }}
      className={linkClasses.link}
    >
      {name}
    </Link>
  );
}

/** "10 · 34 more": how many are listed and how many are not. */
const bound = (shown: number, truncated: number) =>
  truncated > 0 ? `${count(shown)} · ${count(truncated)} more` : count(shown);

function More({ truncated }: Readonly<{ truncated: number }>) {
  return truncated > 0 ? (
    <Text size="sm" c="dimmed">
      {truncated} more not shown.
    </Text>
  ) : null;
}

/** The deepest backlogs and the subscriptions that have stopped being consumed, each on its own cluster. */
export function TopLists({ overview, now }: Readonly<{ overview: EstateOverview; now: number }>) {
  const { topBacklogs, stalled, partial } = overview;
  const incomplete = partial ? ' Part of the estate could not be read, so this may not be everything.' : '';
  const causes = new Set(stalled.items.map((item) => item.cause));
  const sharedCause = stalled.items.length > 1 && causes.size === 1 ? stalled.items[0]?.cause : undefined;
  return (
    <>
      <Panel
        title="Top backlogs"
        about="The subscriptions with the most messages waiting, across every cluster you may read."
        asOf={<Ago at={overview.asOf} now={now} />}
        bound={bound(topBacklogs.items.length, topBacklogs.truncated)}
        to="/subscriptions"
        linkLabel="Open subscriptions"
      >
        {topBacklogs.items.length === 0 ? (
          <EmptyState
            kind="empty"
            title="No backlog"
            description={`No subscription has messages waiting.${incomplete}`}
          />
        ) : (
          <ul className={classes.list}>
            {topBacklogs.items.map((item) => (
              <li key={`${item.cluster.id}:${item.subscriptionId}`} className={classes.entry}>
                <span className={classes.entrySubject} title={item.name}>
                  <SubscriptionLink clusterId={item.cluster.id} subscriptionId={item.subscriptionId} name={item.name} />
                </span>
                <span className={classes.dimmed}>{item.cluster.name}</span>
                <span className={classes.figures}>
                  <BacklogCell backlog={{ ...item.backlog, breakdown: false }} subject={item.name} />
                </span>
              </li>
            ))}
          </ul>
        )}
        <More truncated={topBacklogs.truncated} />
      </Panel>
      <Panel
        title="Stalled subscriptions"
        about="Subscriptions whose consumers stopped taking messages, or that have none while messages wait."
        asOf={<Ago at={overview.asOf} now={now} />}
        bound={overview.consumerHealthEnabled ? bound(stalled.items.length, stalled.truncated) : undefined}
        to="/subscriptions"
        linkLabel="Open subscriptions"
      >
        {!overview.consumerHealthEnabled ? (
          <EmptyState
            kind="empty"
            title="Consumer health is off"
            description="Consumer health is turned off in this installation."
          />
        ) : stalled.items.length === 0 ? (
          <EmptyState kind="empty" title="Nothing stalled" description={`No subscription is stalled.${incomplete}`} />
        ) : (
          <>
            {/* One cause said once when every row shares it, rather than the same sentence under each row. */}
            {sharedCause ? <p className={classes.sharedCause}>{sharedCause}</p> : null}
            <ul className={classes.list}>
              {stalled.items.map((item) => (
                <li key={`${item.cluster.id}:${item.subscriptionId}`} className={classes.entry}>
                  <span className={classes.entrySubject} title={item.name}>
                    <SubscriptionLink
                      clusterId={item.cluster.id}
                      subscriptionId={item.subscriptionId}
                      name={item.name}
                    />
                  </span>
                  <span className={classes.dimmed}>{item.cluster.name}</span>
                  <StatusBadge tone={verdictWords(item.verdict).tone}>{verdictWords(item.verdict).label}</StatusBadge>
                  {sharedCause ? null : <span className={classes.entryCause}>{item.cause}</span>}
                </li>
              ))}
            </ul>
          </>
        )}
        {overview.consumerHealthEnabled ? <More truncated={stalled.truncated} /> : null}
      </Panel>
    </>
  );
}
