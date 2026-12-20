import { Text, VisuallyHidden } from '@mantine/core';

import { StatusBadge } from '../../ui/StatusBadge.tsx';

/** A node's figures are older than the last scrape that should have refreshed them. */
export function StaleBadge() {
  return <StatusBadge tone="warning">stale</StatusBadge>;
}

/** A queue bound to no destination: the table's missing-value mark, named "No destination" for a screen reader. */
export function NoDestination() {
  return (
    <Text span inherit c="dimmed">
      <span aria-hidden>—</span>
      <VisuallyHidden component="span">No destination</VisuallyHidden>
    </Text>
  );
}
