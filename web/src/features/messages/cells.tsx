import { Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import linkClasses from '../../ui/InlineLink.module.css';
import { MiddleTruncate } from '../../ui/table/index.ts';

/** A record written without a key: dimmed words, so a blank is never read as a value that did not load. */
export function NoKey() {
  return (
    <Text span size="xs" c="dimmed">
      no key
    </Text>
  );
}

/** A dead-letter subscription's name, shortened in the middle so its distinguishing end stays in view, as a link to its messages. */
export function SubscriptionLink({
  clusterId,
  subscriptionName,
}: Readonly<{ clusterId: string; subscriptionName: string }>) {
  return (
    <Link
      to={`/clusters/${clusterId}/subscriptions/${encodeURIComponent(subscriptionName)}/messages`}
      className={linkClasses.link}
    >
      <MiddleTruncate text={subscriptionName} />
    </Link>
  );
}
