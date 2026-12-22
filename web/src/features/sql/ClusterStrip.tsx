import { ActionIcon, Button, Menu, Popover } from '@mantine/core';
import { IconDots } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import type { SearchClusterEvent, SearchClusterState } from './api.ts';
import classes from './ClusterStrip.module.css';
import { formatNumber } from '../../ui/number.ts';

/** Beyond this many chips the complete ones fold into one. */
export const COLLAPSE_ABOVE = 8;

const ORDER: Record<SearchClusterState, number> = {
  FAILED: 0,
  NOT_SEARCHED: 1,
  NOT_SUPPORTED: 2,
  PARTIAL: 3,
  RUNNING: 4,
  QUEUED: 5,
  COMPLETE: 6,
};

const REASON_WORD = {
  PERMISSION: 'no permission',
  UNREADABLE: 'needs capture',
  UNMATCHED: 'nothing matched FROM',
  NO_COLUMN: 'cannot match',
  BUDGET: 'budget',
  BUSY: 'busy',
  REVOKED: 'revoked',
} as const;

/** The state in words, after the cluster's name: "Running 1,204", "18 matched", "Unreachable", "Not searched: no permission", "Not matched". */
export function stateWords(c: SearchClusterEvent): string {
  switch (c.state) {
    case 'RUNNING':
      return `Running ${formatNumber(c.examined)}`;
    case 'COMPLETE':
      return `${formatNumber(c.matched)} matched`;
    case 'PARTIAL':
      return `Partial ${formatNumber(c.matched)} matched`;
    case 'FAILED':
      return 'Failed';
    case 'QUEUED':
      return 'Queued';
    case 'NOT_SUPPORTED':
      return 'Not supported';
    case 'NOT_SEARCHED':
      if (c.reason === 'UNMATCHED') return 'Not matched';
      if (c.reason === 'NO_COLUMN') return 'Cannot match';
      if (c.cause?.code === 'UNREACHABLE') return 'Unreachable';
      return c.reason ? `Not searched: ${REASON_WORD[c.reason]}` : 'Not searched';
  }
}

/** The clusters in the order the strip lists them: what needs attention first, then what is still moving. */
export function strippedOrder(clusters: readonly SearchClusterEvent[]): SearchClusterEvent[] {
  return clusters
    .map((c, at) => ({ c, at }))
    .sort((a, b) => ORDER[a.c.state] - ORDER[b.c.state] || a.at - b.at)
    .map(({ c }) => c);
}

function tone(c: SearchClusterEvent): 'danger' | 'warning' | undefined {
  if (c.state === 'FAILED' || c.cause?.code === 'UNREACHABLE') return 'danger';
  if (
    c.state === 'PARTIAL' ||
    (c.state === 'NOT_SEARCHED' && (c.reason === 'BUDGET' || c.reason === 'BUSY' || c.reason === 'UNREADABLE'))
  ) {
    return 'warning';
  }
  return undefined;
}

/** How far a running cluster is, 0 to 1, when the plan had an estimate for it. */
function progressOf(c: SearchClusterEvent, estimate: number | null | undefined): number | null {
  if (c.state !== 'RUNNING' || !estimate || estimate <= 0) return null;
  return Math.min(1, c.examined / estimate);
}

function Chip({
  cluster,
  name,
  estimate,
  pressed,
  onToggle,
}: Readonly<{
  cluster: SearchClusterEvent;
  name: string;
  estimate: number | null | undefined;
  pressed: boolean;
  onToggle: () => void;
}>) {
  const progress = progressOf(cluster, estimate);
  return (
    <Button
      variant="default"
      size="compact-sm"
      className={classes.chip}
      data-tone={tone(cluster)}
      data-state={cluster.state}
      aria-pressed={pressed}
      onClick={onToggle}
    >
      <span className={classes.name}>{name}</span> <span className={classes.state}>{stateWords(cluster)}</span>
      {cluster.source === 'INDEX' ? (
        <>
          {' '}
          <span className={classes.index}>Index</span>
        </>
      ) : null}
      {progress === null ? null : (
        <span className={classes.progress} style={{ '--progress': progress } as React.CSSProperties} aria-hidden />
      )}
    </Button>
  );
}

/** A failed chip's own menu: the cause, the next step and the retry. */
function FailedMenu({
  cluster,
  name,
  onRetry,
}: Readonly<{ cluster: SearchClusterEvent; name: string; onRetry: (id: string) => void }>) {
  return (
    <Menu position="bottom-start" withinPortal>
      <Menu.Target>
        <ActionIcon variant="subtle" size="sm" aria-label={`Why ${name} failed`} className={classes.more}>
          <IconDots size={ICON.sm} aria-hidden />
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Label>{cluster.cause?.message ?? 'It did not answer.'}</Menu.Label>
        {cluster.cause?.next ? <Menu.Label>{cluster.cause.next}</Menu.Label> : null}
        {cluster.retryable ? (
          <Menu.Item onClick={() => onRetry(cluster.clusterId)}>Retry this cluster</Menu.Item>
        ) : null}
      </Menu.Dropdown>
    </Menu>
  );
}

/**
 * One chip per cluster the search reached, from its first `cluster` event (design 2.5). A chip says what the cluster is
 * doing in words, and clicking it filters the grid to that cluster, client side. Past eight chips the complete ones fold
 * into one that opens the list, so what needs attention stays in view.
 */
export function ClusterStrip({
  clusters,
  names,
  estimates,
  filter,
  onFilter,
  onRetry,
}: Readonly<{
  clusters: readonly SearchClusterEvent[];
  /** Cluster id to name, from the plan. */
  names: ReadonlyMap<string, string>;
  /** Cluster id to the plan's estimated message count, for the progress underline. */
  estimates?: ReadonlyMap<string, number | null>;
  /** The cluster the grid is narrowed to, or null. */
  filter: string | null;
  onFilter: (clusterId: string | null) => void;
  onRetry: (clusterId: string) => void;
}>) {
  if (clusters.length === 0) return null;
  const ordered = strippedOrder(clusters);
  const collapse = ordered.length > COLLAPSE_ABOVE;
  const complete = collapse ? ordered.filter((c) => c.state === 'COMPLETE') : [];
  const shown = collapse ? ordered.filter((c) => c.state !== 'COMPLETE') : ordered;
  const nameOf = (c: SearchClusterEvent) => names.get(c.clusterId) ?? c.clusterId;
  const chip = (c: SearchClusterEvent) => (
    <Chip
      cluster={c}
      name={nameOf(c)}
      estimate={estimates?.get(c.clusterId)}
      pressed={filter === c.clusterId}
      onToggle={() => onFilter(filter === c.clusterId ? null : c.clusterId)}
    />
  );
  return (
    <div role="list" aria-label="Clusters searched" className={classes.strip}>
      {shown.map((c) => (
        <div role="listitem" key={c.clusterId} className={classes.item}>
          {chip(c)}
          {c.state === 'FAILED' ? <FailedMenu cluster={c} name={nameOf(c)} onRetry={onRetry} /> : null}
        </div>
      ))}
      {complete.length > 0 ? (
        <div role="listitem" className={classes.item}>
          <Popover position="bottom-start" withinPortal>
            <Popover.Target>
              <Button variant="default" size="compact-sm" className={classes.chip}>
                <span className={classes.state}>{`+${complete.length} complete`}</span>
              </Button>
            </Popover.Target>
            <Popover.Dropdown>
              <ul className={classes.folded} aria-label="Complete clusters">
                {complete.map((c) => (
                  <li key={c.clusterId}>{chip(c)}</li>
                ))}
              </ul>
            </Popover.Dropdown>
          </Popover>
        </div>
      ) : null}
    </div>
  );
}
