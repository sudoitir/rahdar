import { nameOf } from '../../kernel/api/resourceId.ts';
import type { NodePair } from '../../kernel/lanes/api.ts';
import { standOf, type Stand, type SubscriptionHealth } from '../../kernel/lanes/readings.ts';
import { GRAVITY, type Candidate, type Trouble, type TroubledCluster } from '../../kernel/lanes/trouble.ts';
import { clockLabel } from '../../kernel/time/time.ts';
import { notesNotListed } from '../../ui/overview/attentionFact.ts';
import type { ClusterOverviewView, OverviewAttentionItem, OverviewFigure, SubscriptionRow } from './api.ts';
import { attentionRows, clusterLink, sourceNotes } from './words.ts';
import { formatNumber } from '../../ui/number.ts';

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
    gravest: health.notes.at(0),
    subscriptions,
    nodeNames: new Map(pairs.flatMap((p) => p.endpoints.map((e) => [e.id, e.name]))),
    topologyIds: new Map(nodes.items.map((n) => [n.name, n.id])),
  };
}

/** The sources whose items are subscriptions of the cluster. */
const STALLED = 'stalled';
const NEW_DEAD_LETTERS = 'new-dead-letters';
const ofSubscription = (item: OverviewAttentionItem) => item.source === STALLED || item.source === NEW_DEAD_LETTERS;
const bySystem = (item: OverviewAttentionItem) => item.source !== 'alerts' && !ofSubscription(item);
const TONE = { CRITICAL: 'danger', WARNING: 'warning', INFO: 'quiet' } as const;
const withoutStop = (words: string) => words.replace(/\.$/, '');

/** The longest a fact may be to stand in the sentence a page opens with; an explanation goes beside it. */
const IN_SENTENCE = 60;

function headlineOf(subject: string, words: string): Pick<Trouble, 'sentence' | 'why'> {
  const fact = withoutStop(words);
  return fact.length > IN_SENTENCE ? { sentence: subject, why: fact } : { sentence: `${subject}: ${fact}` };
}

/** What the id of an item says after its source: an alert's number, a subscription's id. */
const idOf = (item: OverviewAttentionItem) => item.id.slice(item.source.length + 1);

/** Where an item opens: a subscription opens itself, and not the list it is in. */
const opens = (clusterId: string, item: OverviewAttentionItem) =>
  ofSubscription(item)
    ? { to: `/clusters/${clusterId}/subscriptions`, search: { subscription: idOf(item) } }
    : placeAt(clusterId, item.path ?? 'topology');

function gravityOf(item: OverviewAttentionItem, health: ClusterOverviewView['health']): number {
  if (item.source === NEW_DEAD_LETTERS) return GRAVITY.deadLetters;
  const gravest = health.level === 'CRITICAL' && health.notes.at(0)?.startsWith(item.subject);
  return bySystem(item) && gravest ? GRAVITY.cluster : GRAVITY.rest;
}

/**
 * What the server says needs attention and no line of the page says: what the system itself reports, and an alert or a
 * stalled subscription that the page's own lists do not name, because they failed, are still being read or were cut.
 */
export function uncovered(overview: ClusterOverviewView, named: readonly Trouble[]): Trouble[] {
  const { clusterId, attention, health } = overview;
  const covered = (item: OverviewAttentionItem) => {
    if (item.source === 'alerts') return named.some((t) => t.alerts?.includes(Number(idOf(item))));
    if (ofSubscription(item)) {
      const said = item.source === STALLED ? 'unattended' : 'deadLetters';
      return named.some((t) => t.lane?.[said] && t.search?.subscription === idOf(item));
    }
    // A node of a cluster nobody reaches is part of that one cause.
    const lost = health.reachability === 'UNREACHABLE' && overview.nodes.items.some((n) => n.name === item.subject);
    return lost || named.some((t) => t.silent && t.name === item.subject);
  };
  return attention.items
    .filter((item) => !covered(item))
    .map((item) => ({
      key: `attention:${item.id}`,
      kind: 'finding' as const,
      // The sentence that makes the cluster critical was left to this line, which says the same.
      gravity: gravityOf(item, health),
      name: item.subject,
      clusterId,
      clusterName: '',
      tone: TONE[item.severity],
      fact: withoutStop(item.words),
      ...headlineOf(item.subject, item.words),
      since: item.since ?? null,
      ...opens(clusterId, item),
    }));
}

const more = (n: number, what: string) => `${formatNumber(n)} more ${what}.`;

/** Why a figure is missing. A system that does not report one says so in the figure's own place. */
const missing = (f: OverviewFigure) =>
  f.accuracy === 'UNAVAILABLE' || f.accuracy === 'WITHHELD' || (f.key === 'firing-alerts' && f.value == null)
    ? f.reason
    : null;

/** Which of the page's own reads failed, beside the overview itself. */
export interface Unread {
  /** The largest backlogs. */
  listing: boolean;
  /** Consumer health. */
  health: boolean;
  /** The names of the firing alerts. */
  alerts: boolean;
  /** The pairs of the nodes. */
  pairs: boolean;
}

/** What each failed read leaves out of the page. */
function unreadOf({ attention, figures }: ClusterOverviewView, unread: Unread): string[] {
  const said: string[] = [];
  if (unread.listing) said.push('The largest backlogs could not be read.');
  // The server lists stalled subscriptions among its sources wherever it judges them.
  const judges = attention.sources.some((s) => s.id === STALLED) || figures.state === 'UNAVAILABLE';
  if (unread.health) {
    said.push(
      judges
        ? 'How subscriptions are consumed could not be read.'
        : 'Consumer health is turned off in this installation.',
    );
  }
  if (unread.alerts) said.push('The names of the firing alerts could not be read.');
  if (unread.pairs) said.push('Which nodes are a pair could not be read.');
  return said;
}

/** What the page does not hold, and why: withheld, unread, not current or cut. */
export function gapsOf(overview: ClusterOverviewView, candidates: readonly Candidate[], unread: Unread): string[] {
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
  said.push(...unreadOf(overview, unread));
  said.push(...partialReasons);
  // How many nodes answered stands beside the figure that lacks the others.
  const counted = `${health.nodes.answered} of ${health.nodes.total} nodes answered.`;
  return [...new Set(said.filter((words): words is string => !!words && words !== counted))];
}
