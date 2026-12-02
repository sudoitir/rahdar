import { Link } from '@tanstack/react-router';
import { Text } from '@mantine/core';

import { BacklogCell } from '../../ui/BacklogCell.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { verdictWords } from './verdict.ts';
import type { EstateOverview } from './api.ts';
import classes from './Overview.module.css';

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

function More({ truncated }: Readonly<{ truncated: number }>) {
  return truncated > 0 ? (
    <Text size="sm" c="dimmed">
      {truncated} more not shown.
    </Text>
  ) : null;
}

/** The deepest backlogs and the subscriptions that have stopped being consumed, each on its own cluster. */
export function TopLists({ overview }: Readonly<{ overview: EstateOverview }>) {
  const { topBacklogs, stalled, partial } = overview;
  const incomplete = partial ? ' Part of the estate could not be read, so this may not be everything.' : '';
  return (
    <div className={classes.pair}>
      <Section title="Top backlogs" description="The most messages waiting, across every cluster you may read.">
        {topBacklogs.items.length === 0 ? (
          <Text size="sm">No subscription has messages waiting.{incomplete}</Text>
        ) : (
          <ul className={classes.list}>
            {topBacklogs.items.map((item) => (
              <li key={`${item.cluster.id}:${item.subscriptionId}`} className={classes.row}>
                <span className={classes.subject}>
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
      </Section>
      <Section
        title="Stalled subscriptions"
        description="Consumers that stopped taking messages, or none with messages waiting."
      >
        {!overview.consumerHealthEnabled ? (
          <Text size="sm">Consumer health is turned off in this installation.</Text>
        ) : stalled.items.length === 0 ? (
          <Text size="sm">No subscription is stalled.{incomplete}</Text>
        ) : (
          <ul className={classes.list}>
            {stalled.items.map((item) => (
              <li key={`${item.cluster.id}:${item.subscriptionId}`} className={classes.row}>
                <span className={classes.subject}>
                  <SubscriptionLink clusterId={item.cluster.id} subscriptionId={item.subscriptionId} name={item.name} />
                </span>
                <span className={classes.dimmed}>{item.cluster.name}</span>
                <StatusBadge tone={verdictWords(item.verdict).tone}>{verdictWords(item.verdict).label}</StatusBadge>
                <span className={classes.words}>{item.cause}</span>
              </li>
            ))}
          </ul>
        )}
        {overview.consumerHealthEnabled ? <More truncated={stalled.truncated} /> : null}
      </Section>
    </div>
  );
}
