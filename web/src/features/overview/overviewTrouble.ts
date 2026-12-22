import { nameOf } from '../../kernel/api/resourceId.ts';
import type { NodePair } from '../../kernel/lanes/api.ts';
import { standOf, type Stand, type SubscriptionHealth } from '../../kernel/lanes/readings.ts';
import type { Candidate, Trouble, TroubledCluster } from '../../kernel/lanes/trouble.ts';
import { clockLabel } from '../../kernel/time/time.ts';
import { notesNotListed } from '../../ui/overview/attentionFact.ts';
import type { ClusterOverviewView, OverviewAttentionItem, OverviewFigure, SubscriptionRow } from './api.ts';
import { attentionRows, clusterLink, sourceNotes } from './words.ts';

/**
 * A path of the server's as the router takes it: it writes the text "1" with quotes round it, and the number without,
 * which is how every other link to the same place reads.
 */
export function placeAt(clusterId: string, path: string): Pick<Trouble, 'to' | 'search'> {
  const { to, search } = clusterLink(clusterId, '', path);
  const typed = Object.entries(search ?? {}).map(([k, v]) => [k, /^\d{1,15}$/.test(v) ? Number(v) : v] as const);
  return search ? { to, search: Object.fromEntries(typed) } : { to };
}

/** What the listing alone knows of a subscription: what waits and who consumes, and no rates. */
const listed = (s: SubscriptionRow): Stand => ({
  kind: s.kind,
  waiting: s.backlog.value ?? null,
  consumers: s.totalConsumerCount,
  paused: s.paused,
  arriving: null,
  leaving: null,
  net: null,
  drainEtaSeconds: null,
});

/**
 * The cluster's subscriptions from the two lists that hold them: the listing knows a backlog that is not known, consumer
 * health knows the rates. One that only one of them holds is kept.
 */
export function candidatesOf(rows: readonly SubscriptionRow[], health: readonly SubscriptionHealth[]): Candidate[] {
  const judged = new Map(health.map((h) => [h.subscription, h]));
  const elsewhere = (destination: string | null | undefined, name: string) => {
    const other = destination ? nameOf(destination) : name;
    return other === name ? undefined : other;
  };
  const known = rows.map((s): Candidate => {
    const h = judged.get(s.id);
    return {
      id: s.id,
      name: s.name,
      destination: elsewhere(s.destination, s.name),
      estimate: s.backlog.accuracy === 'ESTIMATE',
      stand: h ? { ...standOf(h), waiting: s.backlog.value ?? null } : listed(s),
    };
  });
  const seen = new Set(rows.map((s) => s.id));
  const rest = health
    .filter((h) => !seen.has(h.subscription))
    .map((h): Candidate => ({
      id: h.subscription,
      name: h.name,
      destination: elsewhere(h.destination, h.name),
      estimate: false,
      stand: standOf(h),
    }));
  return [...known, ...rest].sort((a, b) => (b.stand.waiting ?? 0) - (a.stand.waiting ?? 0));
}

/** The cluster as trouble is read from it. */
export function troubledOf(
  overview: ClusterOverviewView,
  name: string,
  subscriptions: readonly Candidate[],
  pairs: readonly NodePair[],
): TroubledCluster {
  const { clusterId, health, attention, nodes } = overview;
  return {
    id: clusterId,
    name,
    level: health.level,
    reachability: health.reachability,
    answered: health.nodes.answered,
    total: health.nodes.total,
    since: health.since,
    silentNodes: health.silentNodes,
    // A note that opens with a listed finding repeats it.
    notes: notesNotListed(health.notes, attentionRows(clusterId, attention.items.filter(bySystem))),
    subscriptions,
    nodeNames: new Map(pairs.flatMap((p) => p.endpoints.map((e) => [e.id, e.name]))),
    topologyIds: new Map(nodes.items.map((n) => [n.name, n.id])),
  };
}

const bySystem = (item: OverviewAttentionItem) => item.source !== 'alerts' && item.source !== 'stalled';
const TONE = { CRITICAL: 'danger', WARNING: 'warning', INFO: 'quiet' } as const;
const withoutStop = (words: string) => words.replace(/\.$/, '');

/**
 * What the server says needs attention and no line of the page says yet: what the system itself reports, and the alerts
 * and stalled subscriptions when the lists that name them could not be read.
 */
export function uncovered(
  overview: ClusterOverviewView,
  named: readonly Trouble[],
  unread: { alerts: boolean; subscriptions: boolean },
): Trouble[] {
  const { clusterId, attention } = overview;
  const covered = (item: OverviewAttentionItem) => {
    if (item.source === 'alerts') return !unread.alerts;
    if (item.source === 'stalled') return !unread.subscriptions || named.some((t) => t.name === item.subject);
    // A node of a cluster nobody reaches is part of that one cause.
    const lost =
      overview.health.reachability === 'UNREACHABLE' && overview.nodes.items.some((n) => n.name === item.subject);
    return lost || named.some((t) => t.silent && t.name === item.subject);
  };
  return attention.items
    .filter((item) => !covered(item))
    .map((item) => ({
      key: `attention:${item.id}`,
      name: item.subject,
      clusterId,
      clusterName: '',
      tone: TONE[item.severity],
      fact: withoutStop(item.words),
      sentence: `${item.subject}: ${withoutStop(item.words)}`,
      since: item.since ?? null,
      ...placeAt(clusterId, item.path ?? 'topology'),
    }));
}

const more = (n: number, what: string) => `${n.toLocaleString('en-US')} more ${what}.`;

/** Why a figure is missing. A system that does not report one says so in the figure's own place. */
const missing = (f: OverviewFigure) =>
  f.accuracy === 'UNAVAILABLE' || f.accuracy === 'WITHHELD' || (f.key === 'firing-alerts' && f.value == null)
    ? f.reason
    : null;

/** What the page does not hold, and why: withheld, unread, not current or cut. */
export function gapsOf(overview: ClusterOverviewView, candidates: readonly Candidate[]): string[] {
  const { health, attention, figures, nodes, partialReasons } = overview;
  const said: (string | null | undefined)[] = [];
  const { freshness } = health;
  if (freshness?.state === 'STALE') said.push(`Figures last read ${clockLabel(freshness.asOf)}.`);
  if (freshness?.state === 'UNAVAILABLE') said.push(freshness.reason);
  if (health.reachability === 'UNREACHABLE') {
    if (health.lastSeenAt) said.push(`Last answered ${clockLabel(health.lastSeenAt)}.`);
    said.push(...health.notes);
  }
  said.push(...sourceNotes(attention.sources));
  if (health.notesTruncated > 0) said.push(more(health.notesTruncated, 'on its health'));
  if (attention.truncated > 0) said.push(more(attention.truncated, 'need attention'));
  const alerts = figures.shared.find((f) => f.key === 'firing-alerts');
  const alertsSaid = attention.sources.some((s) => s.id === 'alerts' && s.state !== 'OK');
  said.push(...figures.shared.filter((f) => !(alertsSaid && f === alerts)).map(missing));
  // A total that leaves out a subscription is a floor, and says of what.
  if (candidates.some((c) => c.stand.waiting === null)) {
    said.push(figures.shared.find((f) => f.key === 'backlog')?.reason);
  }
  for (const flow of [figures.arriving, figures.leaving]) if (flow.state === 'RESTRICTED') said.push(flow.reason);
  if (nodes.state !== 'OK') said.push(nodes.reason);
  said.push(...partialReasons);
  return [...new Set(said.filter((words): words is string => !!words))];
}
