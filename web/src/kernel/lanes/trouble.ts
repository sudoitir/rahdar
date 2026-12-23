import type { LaneReading, LaneTone } from '../../ui/lane/Lane.tsx';
import type { components } from '../api/schema.d.ts';
import { serverNow } from '../time/time.ts';
import { firesOn, subjectOf } from './alerts.ts';
import type { FiringAlert } from './api.ts';
import {
  clockOf,
  consumerNoun,
  count,
  deadLettersArrive,
  duration,
  inTrouble,
  lowerFirst,
  readingOf,
  signed,
  unattended,
  type DrainClock,
  type Stand,
} from './readings.ts';

export type SilentNode = components['schemas']['SilentNode'];

/** One thing that needs the operator, by its own name: a subscription, a node, a cluster, or what an alert is about. */
export interface Trouble {
  key: string;
  kind: 'cluster' | 'node' | 'alert' | 'subscription' | 'finding';
  name: string;
  /** Undefined for what is wrong in the installation itself. */
  clusterId?: string;
  clusterName: string;
  tone: LaneTone;
  /** How grave it is beside others of its tone: one of `GRAVITY`. */
  gravity: number;
  /** What its state does not already say, in few words; empty when there is nothing to add. */
  fact: string;
  /** The whole sentence, for a page that opens with it; a subscription's is worked out from its lane. */
  sentence?: string;
  /** The same without how long it has lasted, for a reader who is told when it changes and not every minute. */
  steady?: string;
  /** What a finding means and what to do, for a page that opens with it: beside the sentence, and not in it. */
  why?: string;
  /** What a subscription reads, where that is not its own name again. */
  on?: string;
  /** The rules that fire on it. */
  rules?: string;
  /** The `seq` of each firing alert that this line stands for. */
  alerts?: readonly number[];
  /** What it is to the others, and why, after the sentence: "standby of payments-b1". */
  place?: string;
  /** A node, or a whole cluster, that does not answer. */
  silent?: boolean;
  /** A subscription's lane, its backlog and how it stands; a node has none of them. */
  lane?: {
    reading: LaneReading;
    waiting: number | null;
    estimate: boolean;
    clock?: DrainClock;
    growing: number;
    /** Messages wait in it and nobody takes them. */
    unattended: boolean;
    /** New dead letters came to it, and nobody is meant to consume it. */
    deadLetters: boolean;
    /** How many of them, where that is known. */
    newDeadLetters?: number | null;
    /** Whether a node could not be counted, so that there may be more. */
    newDeadLettersAtLeast?: boolean | null;
  };
  since: string | null;
  /** Whether `since` is when a node's silence began or only when it was found. */
  sinceKind?: SilentNode['sinceKind'];
  to: string;
  search?: Record<string, string | number>;
}

/** A subscription that may need the operator, from whichever read holds it. */
export interface Candidate {
  id: string;
  name: string;
  /** What it reads, where that is not its own name again. */
  destination?: string;
  estimate: boolean;
  stand: Stand;
}

export interface TroubledCluster extends ClusterState {
  id: string;
  silentNodes: readonly SilentNode[];
  /** Since when the cluster is as it is, where the server knows. */
  since?: string | null;
  /** The server's sentences on why the cluster is not healthy. */
  notes: readonly string[];
  /** The first of all its sentences, the gravest, where `notes` leaves out what the page says elsewhere. */
  gravest?: string;
  subscriptions: readonly Candidate[];
  /** The nodes by id, where the page knows them. */
  nodeNames?: ReadonlyMap<string, string>;
  /** Topology's own ids of the nodes, by name, where the page knows them: a silent node then opens itself there. */
  topologyIds?: ReadonlyMap<string, string>;
}

const RANK: Record<LaneTone, number> = { danger: 0, warning: 1, quiet: 2 };

/**
 * Within a tone: what puts messages at risk comes before what stopped, and a node nobody stands in for before one whose
 * pair still serves. New dead letters come last: such a queue is often the largest, and never the most urgent.
 */
export const GRAVITY = { cluster: 0, serving: 1, standby: 2, rest: 3, deadLetters: 4 } as const;

const withoutStop = (words: string) => words.replace(/\.$/, '');
const alertTone = (a: FiringAlert): LaneTone => (a.severity.toUpperCase() === 'CRITICAL' ? 'danger' : 'warning');

/** ", for 7 min": exact when the server saw it begin, a lower bound otherwise. */
/** What happened at the start of a silence: a lower bound is when it was found, not when it began. */
export const silenceBegan = (kind: SilentNode['sinceKind']) =>
  kind === 'EXACT' ? 'stopped answering' : 'found not answering';

function lasting(since: string | null | undefined, kind: 'EXACT' | 'FIRST_SEEN' | null | undefined): string {
  if (!since) return '';
  const seconds = Math.max(0, (serverNow() - Date.parse(since)) / 1_000);
  return ` for ${kind === 'EXACT' ? '' : 'at least '}${duration(seconds)}`;
}

/** How a node stands, without for how long. */
const standing = (node: SilentNode) =>
  ({
    NEVER_ANSWERED: 'has not answered yet',
    REFUSED: 'has refused the account',
    NO_ANSWER: 'does not answer',
  })[node.state];

function silence(node: SilentNode): string {
  const time = node.state === 'NEVER_ANSWERED' ? '' : lasting(node.since, node.sinceKind);
  if (!time) return standing(node);
  return `${node.state === 'REFUSED' ? standing(node) : 'has not answered'}${time}`;
}

/**
 * What a silent node is to the others: "standby of payments-b1", or after a failover "payments-b2 serves", because a
 * primary that failed is no standby. Undefined for a node that has no pair.
 */
export function placeOf(node: Pick<SilentNode, 'peers' | 'role'>): string | undefined {
  if (node.peers.length === 0) return undefined;
  const serving = node.peers.find((p) => p.serving);
  if (!serving) return 'no node of its pair serves';
  return node.role === 'BACKUP' ? `standby of ${serving.name}` : `${serving.name} serves`;
}

const SILENT = /^ (is unreachable|did not answer|is not running)\b/;

/**
 * Whether a server's sentence says no more than a silent node's own line. It decides only what is not said twice: a
 * sentence it does not know is shown.
 */
const repeats = (note: string, node: string) => {
  const words = note.replace(/^Node /, '');
  return words.startsWith(node) && SILENT.test(words.slice(node.length));
};

/** Such a sentence says why after a colon. */
function whyOf(name: string, notes: readonly string[]): string | undefined {
  const why = notes
    .find((n) => repeats(n, name))
    ?.split(': ')
    .slice(1)
    .join(': ');
  return why ? withoutStop(why) : undefined;
}

/** An alert that began with a silence, or during it, is that silence; an older one is about something else. */
export const isOutage = (alert: FiringAlert, node: SilentNode | undefined) =>
  node !== undefined && (!node.since || Date.parse(alert.startedAt) >= Date.parse(node.since) - 60_000);

/** Whether an alert says no more than that this node is silent. */
function isSilence(alert: FiringAlert, node: SilentNode): boolean {
  const subject = subjectOf(alert);
  return subject.subscription === undefined && subject.node === node.id && isOutage(alert, node);
}

function silentNodes(cluster: TroubledCluster, alerts: readonly FiringAlert[]): Trouble[] {
  return cluster.silentNodes.map((node) => {
    const words = silence(node);
    const inTopology = cluster.topologyIds?.get(node.name);
    const why = node.reason ? withoutStop(node.reason) : whyOf(node.name, cluster.notes);
    return {
      key: `${cluster.id}:node:${node.id}`,
      kind: 'node',
      name: node.name,
      clusterId: cluster.id,
      clusterName: cluster.name,
      tone: 'danger',
      gravity: node.peers.some((p) => p.serving) ? GRAVITY.standby : GRAVITY.serving,
      fact: words.charAt(0).toUpperCase() + words.slice(1),
      sentence: `${node.name} ${words}`,
      steady: `${node.name} ${standing(node)}`,
      alerts: alerts.filter((a) => isSilence(a, node)).map((a) => a.seq),
      place: [placeOf(node), why && lowerFirst(why)].filter(Boolean).join(', ') || undefined,
      silent: true,
      since: node.since ?? null,
      sinceKind: node.sinceKind,
      to: `/clusters/${cluster.id}/topology`,
      search: inTopology ? { node: inTopology } : undefined,
    };
  });
}

function subscriptionTrouble(cluster: TroubledCluster, s: Candidate, alerts: readonly FiringAlert[]): Trouble[] {
  const own = alerts.filter((a) => firesOn(a, s.name, s.id));
  if (own.length === 0 && !inTrouble(s.stand)) return [];
  const tone = own.some((a) => alertTone(a) === 'danger') ? 'danger' : 'warning';
  const { consumers } = s.stand;
  const people = `${count(consumers)} ${consumerNoun(s.stand)}${consumers === 1 ? '' : 's'}`;
  const rules = [...new Set(own.map((a) => a.ruleName))].join(', ');
  const clock = s.stand.verdict === undefined ? undefined : clockOf(s.stand);
  return [
    {
      key: `${cluster.id}:${s.id}`,
      kind: 'subscription',
      name: s.name,
      clusterId: cluster.id,
      clusterName: cluster.name,
      tone,
      gravity: deadLettersArrive(s.stand) ? GRAVITY.deadLetters : GRAVITY.rest,
      // An alert that says more than the state is named; one on a backlog that grows is the state itself.
      fact: clock?.loud && consumers > 0 ? people : rules,
      on: s.destination,
      rules,
      alerts: own.map((a) => a.seq),
      lane: {
        reading: readingOf(s.stand, tone),
        waiting: s.stand.waiting,
        estimate: s.estimate,
        clock,
        growing: s.stand.net ?? 0,
        unattended: unattended(s.stand),
        deadLetters: deadLettersArrive(s.stand),
        newDeadLetters: s.stand.newDeadLetters,
        newDeadLettersAtLeast: s.stand.newDeadLettersAtLeast,
      },
      since: own.at(0)?.startedAt ?? null,
      to: `/clusters/${cluster.id}/subscriptions`,
      search: { subscription: s.id },
    },
  ];
}

/** An alert on none of the things a page draws: a node that answers, the whole cluster, or the installation. */
function alertTrouble(a: FiringAlert, cluster?: TroubledCluster): Trouble {
  const subject = subjectOf(a);
  const name = subject.subscription ?? cluster?.nodeNames?.get(subject.node ?? '') ?? subject.other;
  const where = cluster?.name ?? 'this installation';
  return {
    key: `alert:${a.seq}`,
    kind: 'alert',
    alerts: [a.seq],
    gravity: GRAVITY.rest,
    name: name ?? a.ruleName,
    clusterId: cluster?.id,
    clusterName: cluster?.name ?? '',
    tone: alertTone(a),
    fact: name ? a.ruleName : 'Firing',
    on: cluster?.nodeNames?.get(subject.foundOn ?? ''),
    sentence: name ? `${name}: ${lowerFirst(a.ruleName)}` : `${a.ruleName}, on ${where}`,
    since: a.startedAt,
    to: cluster ? `/clusters/${cluster.id}/alerts` : '/alerts',
  };
}

/** Everything in one cluster that needs the operator: what does not answer, what an alert names, what nothing consumes. */
function troubleIn(cluster: TroubledCluster, alerts: readonly FiringAlert[]): Trouble[] {
  const own = alerts.filter((a) => a.clusterId === cluster.id);
  const here = { clusterId: cluster.id, clusterName: cluster.name };
  if (cluster.reachability === 'NEVER_CONTACTED') {
    const fact = 'Has not been read yet';
    return [
      {
        ...here,
        key: `${cluster.id}:cluster`,
        kind: 'cluster',
        name: cluster.name,
        tone: 'warning',
        gravity: GRAVITY.serving,
        fact,
        sentence: `${cluster.name} ${lowerFirst(fact)}`,
        since: null,
        to: `/clusters/${cluster.id}/settings`,
        search: { tab: 'clusters-connection' },
      },
      ...own.map((a) => alertTrouble(a, cluster)),
    ];
  }
  const subscriptions = cluster.subscriptions.flatMap((s) => subscriptionTrouble(cluster, s, own));
  const unreachable = cluster.reachability === 'UNREACHABLE';
  const time = lasting(cluster.since, 'FIRST_SEEN');
  const silence = time ? `has not answered${time}` : 'does not answer';
  const nodes: Trouble[] = unreachable
    ? [
        {
          ...here,
          key: `${cluster.id}:cluster`,
          kind: 'cluster',
          name: cluster.name,
          tone: 'danger',
          gravity: GRAVITY.serving,
          fact: silence.charAt(0).toUpperCase() + silence.slice(1),
          sentence: `${cluster.name} ${silence}`,
          steady: `${cluster.name} does not answer`,
          alerts: own.filter((a) => cluster.silentNodes.some((n) => isSilence(a, n))).map((a) => a.seq),
          place: cluster.total > 1 ? `none of its ${cluster.total} nodes` : undefined,
          silent: true,
          since: cluster.since ?? null,
          to: `/clusters/${cluster.id}/topology`,
        },
      ]
    : silentNodes(cluster, own);
  const drawn = (a: FiringAlert) => {
    if (subjectOf(a).subscription) return cluster.subscriptions.some((s) => firesOn(a, s.name, s.id));
    return cluster.silentNodes.some((n) => isSilence(a, n));
  };
  const rest = own.filter((a) => !drawn(a)).map((a) => alertTrouble(a, cluster));
  // A note no line above says still needs saying: the cluster itself is then what is in trouble.
  const notes = unreachable
    ? []
    : cluster.notes.filter((note) => !cluster.silentNodes.some((node) => repeats(note, node.name)));
  const gravest = cluster.gravest ?? cluster.notes.at(0);
  const noted = notes.map((note, i): Trouble => ({
    ...here,
    key: `${cluster.id}:note:${i}`,
    kind: 'cluster',
    // Only the first sentence is sure to be why the cluster is critical: a split brain, and not what else is wrong.
    gravity: cluster.level === 'CRITICAL' && note === gravest ? GRAVITY.cluster : GRAVITY.rest,
    name: cluster.name,
    tone: cluster.level === 'CRITICAL' ? 'danger' : cluster.level === 'OK' ? 'quiet' : 'warning',
    fact: withoutStop(note),
    sentence: `${cluster.name}: ${lowerFirst(withoutStop(note))}`,
    since: null,
    to: `/clusters/${cluster.id}/topology`,
  }));
  return [...nodes, ...rest, ...noted, ...subscriptions];
}

/** The worst first: by tone, by how grave it is in it, then by how much waits. */
export const ranked = (troubles: readonly Trouble[]): Trouble[] =>
  [...troubles].sort(
    (a, b) => RANK[a.tone] - RANK[b.tone] || a.gravity - b.gravity || (b.lane?.waiting ?? 0) - (a.lane?.waiting ?? 0),
  );

/** What needs the operator across `clusters`, worst first, then by how much waits. */
export function troubleOf(clusters: readonly TroubledCluster[], alerts: readonly FiringAlert[]): Trouble[] {
  const known = new Set(clusters.map((c) => c.id));
  const elsewhere = alerts.filter((a) => !a.clusterId || !known.has(a.clusterId));
  return ranked([
    ...clusters.flatMap((cluster) => troubleIn(cluster, alerts)),
    ...elsewhere.map((a) => alertTrouble(a)),
  ]);
}

/**
 * The one a page leads with: the troubled subscription that grows fastest, because it is the one that will not wait.
 * A dead-letter queue leads only where nothing else is in trouble.
 */
export function leadOf(troubles: readonly Trouble[]): Trouble | undefined {
  return troubles
    .filter((t) => t.lane !== undefined && t.lane.waiting !== null)
    .sort(
      (a, b) =>
        Number(a.lane?.deadLetters) - Number(b.lane?.deadLetters) || (b.lane?.growing ?? 0) - (a.lane?.growing ?? 0),
    )
    .at(0);
}

/** "12 new dead letters", or "at least 12" where a node could not be counted. */
function freshOf({ newDeadLetters: n, newDeadLettersAtLeast }: NonNullable<Trouble['lane']>): string {
  if (!n) return 'new dead letters';
  return `${newDeadLettersAtLeast ? 'at least ' : ''}${count(n)} new dead ${n === 1 ? 'letter' : 'letters'}`;
}

/** One plain sentence for what a page opens with: "payments-b2 has not answered for 7 min". */
export function sentenceOf(t: Trouble): string {
  if (!t.lane) return t.sentence ?? `${t.name}: ${lowerFirst(t.fact)}`;
  const { waiting: depth, estimate, clock } = t.lane;
  const waiting =
    depth === null ? 'its backlog is unknown' : `${signed(estimate ? '≈' : undefined, count(depth))} waiting`;
  const words = clock?.words ?? '';
  switch (clock?.state) {
    case 'dead-letters':
      return `${t.name}: ${freshOf(t.lane)}, ${waiting}`;
    case 'deserted':
      return `${t.name} has ${lowerFirst(words)}, ${waiting}`;
    case 'growing':
      return `${t.name} is ${lowerFirst(words)}, ${waiting}`;
    case 'stalled':
      return `${t.name} has stalled, ${waiting}`;
    case 'paused':
      return `${t.name} is paused, ${waiting}`;
    default:
      return `${t.name}: ${lowerFirst(t.rules || t.fact || words)}, ${waiting}`;
  }
}

/** The sentence without the figures and the time that move while the trouble stays the same. */
export function steadyOf(t: Trouble): string {
  if (!t.lane) return t.steady ?? sentenceOf(t);
  const { clock } = t.lane;
  switch (clock?.state) {
    case 'dead-letters':
    case 'deserted':
      return `${t.name} has ${lowerFirst(clock.words)}`;
    case 'growing':
      return `${t.name} is growing`;
    case 'stalled':
      return `${t.name} has stalled`;
    case 'paused':
      return `${t.name} is paused`;
    default:
  }
  return t.rules ? `${t.name}: ${lowerFirst(t.rules)}` : `${t.name} needs attention`;
}

/** How a troubled subscription stands, in the words of what is wrong: its own state, or the alert that fires on it. */
export function stateOf(t: Trouble): string {
  const words = t.lane?.clock?.words ?? '';
  return t.lane?.clock?.loud || !t.fact ? words : t.fact;
}

/** Where a trouble is, and what it reads: "events, on Page.Views". */
export const whereOf = (t: Trouble) =>
  [t.clusterName === t.name ? '' : t.clusterName, t.on && `on ${t.on}`].filter(Boolean).join(', ');

/** The cause a page opens with: the worst trouble, so a split brain before a node, and a node before the queues that suffer. */
export function causeOf(troubles: readonly Trouble[]): Trouble | undefined {
  return ranked(troubles).find((t) => t.tone !== 'quiet');
}

/** How a cluster was last read, in the words both the estate and a cluster's own overview use. */
export interface ClusterState {
  name: string;
  level: 'OK' | 'DEGRADED' | 'CRITICAL' | 'UNKNOWN';
  reachability: 'NEVER_CONTACTED' | 'UNREACHABLE' | 'PARTIAL' | 'REACHABLE';
  answered: number;
  total: number;
}

/**
 * Why a cluster with no trouble to name may still not be called healthy; undefined when it may. A page says "healthy"
 * only of what was read whole and found well, never of what nobody could read.
 */
export function unwellOf(c: ClusterState): { words: string; tone: LaneTone } | undefined {
  if (c.reachability === 'NEVER_CONTACTED') return { words: `${c.name} has not been read yet`, tone: 'quiet' };
  if (c.reachability === 'UNREACHABLE') return { words: `${c.name} does not answer`, tone: 'danger' };
  if (c.level === 'CRITICAL') return { words: `${c.name} is in a critical state`, tone: 'danger' };
  if (c.answered < c.total) {
    return { words: `${c.total - c.answered} of ${c.total} nodes of ${c.name} do not answer`, tone: 'danger' };
  }
  if (c.level === 'DEGRADED') return { words: `${c.name} is degraded`, tone: 'warning' };
  if (c.level === 'UNKNOWN') return { words: `The health of ${c.name} is unknown`, tone: 'quiet' };
  return undefined;
}
