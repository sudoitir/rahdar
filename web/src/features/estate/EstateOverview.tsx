import { useEffect, useState } from 'react';
import { Button } from '@mantine/core';
import { IconSearch } from '@tabler/icons-react';
import { spotlight } from '@mantine/spotlight';

import { Ago } from '../../kernel/time/Ago.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { NoClusters, RegisterCluster } from '../clusters/index.ts';
import { useEstateOverview } from './api.ts';
import { AttentionStrip } from './AttentionStrip.tsx';
import { ClusterTable } from './ClusterTable.tsx';
import { RecentChanges } from './RecentChanges.tsx';
import { Totals } from './Totals.tsx';
import { TopLists } from './TopLists.tsx';
import classes from './Overview.module.css';

/** The clock the "Updated … ago" line reads: the age of a read moves on between reads. */
function useNow(everyMs = 5_000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), everyMs);
    return () => clearInterval(id);
  }, [everyMs]);
  return now;
}

/**
 * The Dashboard's content (`estate.dashboard`): one read of the whole estate, shown as what needs attention, the
 * totals, the clusters by system, the top lists and the recent changes. `HomeView` owns the page and its h1. With no
 * cluster it explains what a cluster is and offers to register one.
 */
export function EstateOverview() {
  const query = useEstateOverview();
  const now = useNow();
  const overview = query.data;

  if (!overview) {
    if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} />;
    return <LoadingState label="Loading the estate" blockSize="24rem" />;
  }
  if (overview.totals.clusters === 0 && overview.systems.length === 0) {
    return <NoClusters action={<RegisterCluster />} />;
  }

  return (
    <>
      <div className={classes.bar}>
        <span className={classes.updated}>
          Updated <Ago at={overview.asOf} now={now} />
        </span>
        <Button variant="default" leftSection={<IconSearch size={16} aria-hidden />} onClick={() => spotlight.open()}>
          Find across clusters
        </Button>
      </div>
      {query.isError ? (
        <Notice
          tone="warning"
          title="The latest read failed"
          action={
            <Button variant="default" size="xs" onClick={() => void query.refetch()}>
              Retry
            </Button>
          }
        >
          What is shown is from the last read that worked, {<Ago at={overview.asOf} now={now} />}.
        </Notice>
      ) : null}
      <AttentionStrip overview={overview} />
      <Totals overview={overview} />
      <ClusterTable overview={overview} now={now} />
      <TopLists overview={overview} />
      <RecentChanges overview={overview} now={now} />
    </>
  );
}
