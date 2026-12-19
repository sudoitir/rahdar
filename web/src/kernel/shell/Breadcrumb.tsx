import { Anchor, Breadcrumbs, Text } from '@mantine/core';
import { Link, useLocation } from '@tanstack/react-router';

import { useCurrentView } from '../nav/currentView.ts';
import { useEstateView } from '../nav/estateNav.ts';
import { clusterViewPath } from '../nav/viewPath.ts';
import { useTitleParts } from './pageTitle.ts';
import { useClusterSummary } from './useClusterSystem.ts';
import classes from './Breadcrumb.module.css';

/**
 * Where the operator is (ADR-0109, ADR-0235), starting at the estate: Estate › cluster › group › view › open
 * resource inside a cluster, and Estate › group › page › open resource everywhere else. The last crumb is the
 * current page, at text colour; the ones before it that are places are dimmed links back to them, and a group,
 * which is not a place, is dimmed text.
 */
export function Breadcrumb() {
  const view = useCurrentView();
  const estate = useEstateView();
  const { cluster: named, resource } = useTitleParts();
  // The cluster's name from its own read, or, when that failed, from the clusters list: a failed view keeps its trail.
  const listed = useClusterSummary(view && !named ? view.clusterId : undefined)?.name;
  const cluster = named ?? listed;
  const { pathname } = useLocation();
  const crumbs: { label: string; to?: string }[] = [{ label: 'Estate', to: '/' }];
  if (view) {
    // Until the cluster's name arrives the line keeps its height and stays empty, so the trail appears
    // whole instead of sliding when a placeholder name is replaced.
    if (!cluster) return <div className={classes.line} aria-hidden="true" />;
    crumbs.push({ label: cluster, to: `/clusters/${view.clusterId}` });
    if (view.item) {
      if (view.groupLabel) crumbs.push({ label: view.groupLabel });
      crumbs.push({ label: view.item.label, to: clusterViewPath(view.clusterId, view.item.path) });
    }
  } else if (estate?.item) {
    if (estate.groupLabel) crumbs.push({ label: estate.groupLabel });
    crumbs.push({ label: estate.item.label, to: `/${estate.item.path}` });
  } else if (pathname === '/account') {
    // The account is reached from the user menu, not the sidebar, but is still a place in the estate.
    crumbs.push({ label: 'Account', to: '/account' });
  } else if (pathname === '/design-system') {
    crumbs.push({ label: 'Design system', to: '/design-system' });
  }
  if (resource) crumbs.push({ label: resource });

  return (
    <nav aria-label="Breadcrumb" className={classes.line}>
      <Breadcrumbs separator="›" separatorMargin="xs" fz="xs">
        {crumbs.map((crumb, i) => {
          const last = i === crumbs.length - 1;
          return last || !crumb.to ? (
            <Text
              key={crumb.to ?? crumb.label}
              size="xs"
              className={last ? classes.current : classes.dimmed}
              aria-current={last ? 'page' : undefined}
              truncate
              maw="40ch"
            >
              {crumb.label}
            </Text>
          ) : (
            <Anchor
              key={crumb.to ?? crumb.label}
              component={Link}
              to={crumb.to}
              size="xs"
              underline="never"
              className={classes.link}
            >
              {crumb.label}
            </Anchor>
          );
        })}
      </Breadcrumbs>
    </nav>
  );
}
