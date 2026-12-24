import { Button } from '@mantine/core';

import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { clockLabel, toServerMs } from '../time/time.ts';
import { useDisplayZone } from '../time/timezone.ts';
import classes from './NotRefreshed.module.css';

/**
 * Over content whose last refresh failed: it is still there, and this says from when it is. Nothing while the reads
 * succeed, or before the first one did; `unreadable` decides when the failure takes the content's place instead.
 */
export function NotRefreshed({
  query,
}: Readonly<{
  query: {
    isError: boolean;
    data: unknown;
    dataUpdatedAt: number;
    isFetching: boolean;
    refetch: () => Promise<unknown>;
  };
}>) {
  useDisplayZone();
  if (!query.isError || query.data === undefined) return null;
  return (
    <output className={classes.line}>
      <StatusBadge tone="warning">Not current</StatusBadge>
      <span>The last refresh failed. This was read at {clockLabel(toServerMs(query.dataUpdatedAt))}.</span>
      <Button variant="default" size="compact-xs" loading={query.isFetching} onClick={() => void query.refetch()}>
        Retry
      </Button>
    </output>
  );
}
