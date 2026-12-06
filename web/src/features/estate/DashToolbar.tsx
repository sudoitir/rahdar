import { Button } from '@mantine/core';
import { IconSearch } from '@tabler/icons-react';
import { spotlight } from '@mantine/spotlight';

import { usePollingPaused } from '../../kernel/api/polling.ts';
import { RangePicker } from '../../kernel/metrics/RangePicker.tsx';
import { Ago } from '../../kernel/time/Ago.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import type { EstateOverview } from './api.ts';
import { clustersOf } from './clusterState.ts';
import classes from './Overview.module.css';
import { ICON } from '../../ui/icons.ts';

/** "22 of 24 clusters current, 1 stale, 1 unavailable": how many of the clusters listed answer with current figures. */
function freshnessSummary(overview: EstateOverview): string {
  const clusters = clustersOf(overview);
  const stale = clusters.filter((c) => c.freshness.state === 'STALE').length;
  const unavailable = clusters.filter((c) => c.freshness.state === 'UNAVAILABLE').length;
  const current = clusters.length - stale - unavailable;
  const noun = clusters.length === 1 ? 'cluster' : 'clusters';
  if (stale + unavailable === 0) return `all ${clusters.length} ${noun} current`;
  const rest = [stale > 0 && `${stale} stale`, unavailable > 0 && `${unavailable} unavailable`].filter(Boolean);
  return `${current} of ${clusters.length} ${noun} current, ${rest.join(', ')}`;
}

/**
 * The row above the panels: the history range, the Dashboard's own freshness (when it was read and how many clusters
 * are current), and Find. The one pause control and the live indicator are the header's; this row only states
 * "Refreshing paused" when it is, and a failed read with a way to try again.
 */
export function DashToolbar({
  overview,
  now,
  failed,
  onRetry,
}: Readonly<{ overview: EstateOverview; now: number; failed: boolean; onRetry: () => void }>) {
  const paused = usePollingPaused();
  let status;
  if (paused) {
    status = (
      <>
        Refreshing paused · read <Ago at={overview.asOf} now={now} />
      </>
    );
  } else if (failed) {
    status = (
      <>
        The latest read failed · showing the read from <Ago at={overview.asOf} now={now} />{' '}
        <Button variant="default" size="compact-xs" onClick={onRetry}>
          Retry
        </Button>
      </>
    );
  } else {
    status = (
      <>
        Read <Ago at={overview.asOf} now={now} /> · {freshnessSummary(overview)}
      </>
    );
  }
  return (
    <Toolbar
      label="Dashboard"
      start={
        <>
          <RangePicker />
          <span className={classes.updated} data-failed={failed || undefined}>
            {status}
          </span>
        </>
      }
      end={
        <Button
          variant="default"
          leftSection={<IconSearch size={ICON.md} aria-hidden />}
          onClick={() => spotlight.open()}
        >
          Find across clusters
        </Button>
      }
    />
  );
}
