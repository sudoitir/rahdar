import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useCurrentView } from '../nav/currentView.ts';
import { useTitleParts } from './pageTitle.ts';
import { useClusterSummary } from './useClusterSystem.ts';
import classes from './Breadcrumb.module.css';

/**
 * The start of the page's title line: the cluster the page belongs to, as the way back to it. The page's own title ends
 * the line in the same type (`PageHeader`), so the trail and the title are one thing. Outside a cluster there is
 * nothing before the title: the sidebar says which page of the estate is open.
 */
export function Breadcrumb() {
  const view = useCurrentView();
  const { cluster: named } = useTitleParts();
  // The cluster's name from its own read, or, when that failed, from the clusters list: a failed view keeps its trail.
  const listed = useClusterSummary(view && !named ? view.clusterId : undefined)?.name;
  const cluster = named ?? listed;
  if (!view || !cluster) return null;
  return (
    <Anchor
      component={Link}
      to={`/clusters/${view.clusterId}`}
      // Marked as the current page only where it is, not on every view under it.
      activeOptions={{ exact: true }}
      underline="never"
      inherit
      className={classes.link}
    >
      {cluster}
    </Anchor>
  );
}
