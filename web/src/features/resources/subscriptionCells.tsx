import { Text } from '@mantine/core';

import { StatusBadge } from '../../ui/StatusBadge.tsx';

/** A node's figures are older than the last scrape that should have refreshed them. */
export function StaleBadge() {
  return <StatusBadge tone="warning">stale</StatusBadge>;
}

/** A queue bound to no destination, dimmed so the word never reads as a destination named "None". */
export function NoDestination() {
  return (
    <Text span inherit c="dimmed">
      None
    </Text>
  );
}
