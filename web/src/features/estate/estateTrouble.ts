import { lowerFirst, standOfRow } from '../../kernel/lanes/readings.ts';
import { GRAVITY, type Trouble, type TroubledCluster } from '../../kernel/lanes/trouble.ts';
import type { EstateAttentionItem, EstateClusterRow, EstateOverview } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

export type Placed = EstateClusterRow & { system: { id: string; name: string } };

/** Every cluster with the system it runs, in the order of the server's groups. */
export const placedOf = (overview: EstateOverview): Placed[] =>
  overview.systems.flatMap((s) => s.clusters.map((c) => ({ ...c, system: s.system })));

/** The clusters as trouble is read from them, all from the one overview. */
export function troubledOf(overview: EstateOverview, clusters: readonly Placed[]): TroubledCluster[] {
  return clusters.map((c) => ({
    id: c.id,
    name: c.name,
    level: c.health,
    reachability: c.reachability,
    answered: c.nodes.reachable,
    total: c.nodes.total,
    since: overview.attention.items.find((i) => i.kind === 'CLUSTER_UNREACHABLE' && i.clusterId === c.id)?.since,
    silentNodes: c.silentNodes,
    notes: c.healthNotes,
    subscriptions: overview.troubled.items
      .filter((t) => t.cluster.id === c.id)
      .map((t) => ({
        id: t.subscriptionId,
        name: t.name,
        destination: t.destination && t.destination !== t.name ? t.destination : undefined,
        estimate: t.backlog.accuracy === 'ESTIMATE',
        stand: standOfRow(t),
      })),
  }));
}

const TONE = { critical: 'danger', warning: 'warning', info: 'quiet' } as const;

/** Where a finding opens. */
function placeOf({ target }: EstateAttentionItem): Pick<Trouble, 'to' | 'search'> {
  if (target.view === 'approval') return { to: `/approvals/${target.id}` };
  if (target.view === 'alerts') return { to: '/alerts', search: { cluster: target.id } };
  return { to: `/clusters/${target.id}` };
}

/**
 * What the server says needs attention and no line of the page names yet: a decision that waits for the operator, and,
 * while the names are not read, that something is wrong at all. An item counts as said only when a line says it: that
 * its list was asked for is not enough.
 */
export function uncovered(overview: EstateOverview, named: readonly Trouble[]): Trouble[] {
  const covered = (item: EstateAttentionItem) => {
    const own = named.filter((t) => t.clusterId === item.clusterId);
    switch (item.kind) {
      case 'APPROVAL':
        return false;
      case 'ALERT':
        return own.some((t) => t.alerts?.length);
      case 'STALLED_SUBSCRIPTIONS':
        return own.some((t) => t.lane?.unattended);
      case 'DEAD_LETTERS_ARRIVING':
        return own.some((t) => t.lane?.deadLetters);
      default:
        return own.some((t) => t.kind === 'cluster' || t.kind === 'node');
    }
  };
  return overview.attention.items
    .filter((item) => !covered(item))
    .map((item) => {
      const fact = item.words.replace(/\.$/, '');
      return {
        key: `attention:${item.kind}:${item.target.id}`,
        kind: 'finding' as const,
        gravity: item.kind === 'DEAD_LETTERS_ARRIVING' ? GRAVITY.deadLetters : GRAVITY.rest,
        name: item.subject,
        clusterId: item.clusterId ?? undefined,
        clusterName: item.clusterName ?? '',
        tone: TONE[item.severity],
        fact,
        sentence: `${item.subject}: ${lowerFirst(fact)}`,
        since: item.since ?? null,
        ...placeOf(item),
      };
    });
}

const more = (n: number, what: string) => `${formatNumber(n)} more ${what}.`;

/** What the page does not hold, and why: turned off, withheld, unread or cut. */
export function gapsOf(
  overview: EstateOverview,
  clusters: readonly Placed[],
  firing: { isError: boolean; data?: { data: readonly unknown[]; count?: number | null } },
): string[] {
  const said: string[] = [];
  const alerts = overview.totals.firingAlerts;
  const withheld = clusters.filter((c) => c.firingAlerts == null).map((c) => c.name);
  if (alerts.state !== 'OK') said.push(alerts.reason ?? 'The firing alerts are not shown.');
  else if (firing.isError) said.push('The names of the firing alerts could not be read.');
  if (overview.alertingEnabled && withheld.length > 0) {
    said.push(`Alerts of ${withheld.join(', ')} are withheld: they need alert:read.`);
  }
  for (const c of clusters) {
    // Of a cluster nobody reaches its silence is the one thing said, and the rest follows from it.
    if (c.healthNotesTruncated > 0 && c.reachability !== 'UNREACHABLE') {
      said.push(more(c.healthNotesTruncated, `on the health of ${c.name}`));
    }
  }
  const unnamed = (firing.data?.count ?? 0) - (firing.data?.data.length ?? 0);
  if (unnamed > 0) said.push(more(unnamed, unnamed === 1 ? 'alert fires' : 'alerts fire'));
  if (!overview.consumerHealthEnabled) said.push('Consumer health is turned off in this installation.');
  const { truncated } = overview.troubled;
  if (truncated > 0) said.push(more(truncated, truncated === 1 ? 'subscription needs you' : 'subscriptions need you'));
  if (overview.attention.truncated > 0) said.push(more(overview.attention.truncated, 'need attention'));
  return said;
}
