import { useEffect, useMemo, useState } from 'react';

import { ErrorState } from '../../ui/ErrorState.tsx';
import { NoClusters, RegisterCluster } from '../clusters/index.ts';
import { environmentNames, useEstateOverview, useEstateSeries } from './api.ts';
import { Attention } from './Attention.tsx';
import { ClusterGrid } from './ClusterGrid.tsx';
import { DashToolbar } from './DashToolbar.tsx';
import { KpiBand } from './KpiBand.tsx';
import classes from './Overview.module.css';
import { OverviewSkeleton } from './OverviewSkeleton.tsx';
import { RecentChanges } from './RecentChanges.tsx';
import { TopLists } from './TopLists.tsx';
import { ContributorStrip, SplitToggle, Trends } from './Trends.tsx';
import { useDashboardSearch } from './useDashboardSearch.ts';
import { find, includedClusters, ADDED } from './trendData.ts';

/** The clock the figures' ages read: the age of a read moves on between reads. */
function useNow(everyMs = 5_000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), everyMs);
    return () => clearInterval(id);
  }, [everyMs]);
  return now;
}

/**
 * The Dashboard's content (`estate.dashboard`): what needs attention first, then the totals, the estate over time, the
 * clusters by system, the top lists and the recent changes. `HomeView` owns the page and its h1. It makes two reads
 * whatever the number of clusters: the overview and the history of the range in the URL. With no cluster it explains
 * what a cluster is and offers to register one.
 */
export function EstateOverview() {
  const query = useEstateOverview();
  const { search, update } = useDashboardSearch();
  const seriesQuery = useEstateSeries(search.range);
  const now = useNow();
  const overview = query.data;
  const names = useMemo(() => (overview ? environmentNames(overview) : new Map<string, string>()), [overview]);

  if (!overview) {
    if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} />;
    return <OverviewSkeleton />;
  }
  if (overview.totals.clusters === 0 && overview.systems.length === 0) {
    return <NoClusters action={<RegisterCluster />} />;
  }

  const read = {
    data: seriesQuery.data,
    isPending: seriesQuery.isPending,
    error: seriesQuery.error,
    refetch: () => void seriesQuery.refetch(),
  };
  const added = read.data ? find(read.data, ADDED) : undefined;
  const included = read.data && added ? includedClusters(read.data, added) : undefined;

  return (
    <div className={classes.page}>
      <DashToolbar overview={overview} now={now} failed={query.isError} onRetry={() => void query.refetch()} />
      <Attention overview={overview} now={now} environmentNames={names} />
      <KpiBand overview={overview} read={read} range={search.range} />
      <Trends
        read={read}
        range={search.range}
        control={
          <SplitToggle
            checked={search.split === 'cluster'}
            clusters={included}
            onChange={(on) => update({ split: on ? 'cluster' : undefined })}
          />
        }
      />
      {search.split === 'cluster' ? <ContributorStrip read={read} range={search.range} /> : null}
      <ClusterGrid overview={overview} now={now} />
      <div className={classes.bottom}>
        <TopLists overview={overview} now={now} />
        <RecentChanges overview={overview} now={now} />
      </div>
    </div>
  );
}
