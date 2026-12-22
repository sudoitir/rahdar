import type { LaneReading, LaneTone } from '../../ui/lane/Lane.tsx';
import type { components } from '../api/schema.d.ts';
import { serverNow } from '../time/time.ts';
import { firesOn, subjectOf } from './alerts.ts';
import type { FiringAlert } from './api.ts';
import {
  clockOf,
  consumerNoun,
  count,
  duration,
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
  name: string;
  /** Undefined for what is wrong in the installation itself. */
  clusterId?: string;
  clusterName: string;
  tone: LaneTone;
  /** What its state does not already say, in few words; empty when there is nothing to add. */
  fact: string;
  /** The whole sentence, for a page that opens with it; a subscription's is worked out from its lane. */
  sentence?: string;
  /** What it is to the others, and why, after the sentence: "standby of payments-b1". */
  place?: string;
  /** A node, or a whole cluster, that does not answer. */
  silent?: boolean;
  /** A subscription's lane, its backlog and how it stands; a node has none of them. */
  lane?: { reading: LaneReading; waiting: number | null; estimate: boolean; clock?: DrainClock; growing: number };
  since: string | null;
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
  subscriptions: readonly Candidate[];
  /** The nodes by id, where the page knows them. */
  nodeNames?: ReadonlyMap<string, string>;
  /** Topology's own ids of the nodes, by name, where the page knows them: a silent node then opens itself there. */
  topologyIds?: ReadonlyMap<string, string>;
}

const RANK: Record<LaneTone, number> = { danger: 0, warning: 1, quiet: 2 };

const lowerFirst = (words: string) => words.charAt(0).toLowerCase() + words.slice(1);
const withoutStop = (words: string) => words.replace(/\.$/, '');
const alertTone = (a: FiringAlert): LaneTone => (a.severity.toUpperCase() === 'CRITICAL' ? 'danger' : 'warning');

/** ", for 7 min": exact when the server saw it begin, a lower bound otherwise. */
function lasting(since: string | null | undefined, kind: 'EXACT' | 'FIRST_SEEN' | null | undefined): string {
  if (!since) return '';
  const seconds = Math.max(0, (serverNow() - Date.parse(since)) / 1_000);
  return ` for ${kind === 'EXACT' ? '' : 'at least '}${duration(seconds)}`;
}

function silence(node: SilentNode): string {
  if (node.state === 'NEVER_ANSWERED') return 'has not answered yet';
  const time = lasting(node.since, node.sinceKind);
  if (node.state === 'REFUSED') return `has refused the account${time}`;
  return time ? `has not answered${time}` : 'does not answer';
}

/** What a silent node is to the others: "standby of payments-b1". Undefined for a node that has no pair. */
export function placeOf(node: Pick<SilentNode, 'peers'>): string | undefined {
  if (node.peers.length === 0) return undefined;
  const serving = node.peers.find((p) => p.serving);
  return serving ? `standby of ${serving.name}` : 'no node of its pair serves';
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

function silentNodes(cluster: TroubledCluster): Trouble[] {
  return cluster.silentNodes.map((node) => {
    const words = silence(node);
    const inTopology = cluster.topologyIds?.get(node.name);
    const why = node.reason ? withoutStop(node.reason) : whyOf(node.name, cluster.notes);
    return {
      key: `${cluster.id}:node:${node.id}`,
      name: node.name,
      clusterId: cluster.id,
      clusterName: cluster.name,
      tone: 'danger',
      fact: words.charAt(0).toUpperCase() + words.slice(1),
      sentence: `${node.name} ${words}`,
      place: [placeOf(node), why && lowerFirst(why)].filter(Boolean).join(', ') || undefined,
      silent: true,
      since: node.since ?? null,
      to: `/clusters/${cluster.id}/topology`,
      search: inTopology ? { node: inTopology } : undefined,
    };
  });
}

function subscriptionTrouble(cluster: TroubledCluster, s: Candidate, alerts: readonly FiringAlert[]): Trouble[] {
  const own = alerts.filter((a) => firesOn(a, s.name, s.id));
  if (own.length === 0 && !unattended(s.stand)) return [];
  const tone = own.some((a) => alertTone(a) === 'danger') ? 'danger' : 'warning';
  const { consumers } = s.stand;
  const people = `${count(consumers)} ${consumerNoun(s.stand)}${consumers === 1 ? '' : 's'}`;
  const rules = [...new Set(own.map((a) => a.ruleName))].join(', ');
  const clock = s.stand.verdict === undefined ? undefined : clockOf(s.stand);
  return [
    {
      key: `${cluster.id}:${s.id}`,
      name: s.name,
      clusterId: cluster.id,
      clusterName: cluster.name,
      tone,
      // An alert that says more than the state is named; one on a backlog that grows is the state itself.
      fact: s.destination ? `On ${s.destination}` : clock?.loud && consumers > 0 ? people : rules,
      lane: {
        reading: readingOf(s.stand, tone),
        waiting: s.stand.waiting,
        estimate: s.estimate,
        clock,
        growing: s.stand.net ?? 0,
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
    name: name ?? a.ruleName,
    clusterId: cluster?.id,
    clusterName: cluster?.name ?? '',
    tone: alertTone(a),
    fact: name ? a.ruleName : 'Firing',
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
        name: cluster.name,
        tone: 'warning',
        fact,
        sentence: `${cluster.name} ${lowerFirst(fact)}`,
        since: null,
        to: `/clusters/${cluster.id}/settings`,
        search: { tab: 'clusters-connection' },
      },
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
          name: cluster.name,
          tone: 'danger',
          fact: silence.charAt(0).toUpperCase() + silence.slice(1),
          sentence: `${cluster.name} ${silence}`,
          place: cluster.total > 1 ? `none of its ${cluster.total} nodes` : undefined,
          silent: true,
          since: cluster.since ?? null,
          to: `/clusters/${cluster.id}/topology`,
        },
      ]
    : silentNodes(cluster);
  const drawn = (a: FiringAlert) => {
    const { node, subscription } = subjectOf(a);
    if (subscription) return cluster.subscriptions.some((s) => firesOn(a, s.name, s.id));
    return isOutage(
      a,
      cluster.silentNodes.find((n) => n.id === node),
    );
  };
  const rest = own.filter((a) => !drawn(a)).map((a) => alertTrouble(a, cluster));
  // A note no line above says still needs saying: the cluster itself is then what is in trouble.
  const notes = unreachable
    ? []
    : cluster.notes.filter((note) => !cluster.silentNodes.some((node) => repeats(note, node.name)));
  const noted = notes.map((note, i): Trouble => ({
    ...here,
    key: `${cluster.id}:note:${i}`,
    name: cluster.name,
    tone: cluster.level === 'CRITICAL' ? 'danger' : cluster.level === 'OK' ? 'quiet' : 'warning',
    fact: withoutStop(note),
    sentence: `${cluster.name}: ${lowerFirst(withoutStop(note))}`,
    since: null,
    to: `/clusters/${cluster.id}/topology`,
  }));
  return [...nodes, ...rest, ...noted, ...subscriptions];
}

/** What needs the operator across `clusters`, worst first, then by how much waits. */
export function troubleOf(clusters: readonly TroubledCluster[], alerts: readonly FiringAlert[]): Trouble[] {
  const known = new Set(clusters.map((c) => c.id));
  const elsewhere = alerts.filter((a) => !a.clusterId || !known.has(a.clusterId));
  return [...clusters.flatMap((cluster) => troubleIn(cluster, alerts)), ...elsewhere.map((a) => alertTrouble(a))].sort(
    (a, b) => RANK[a.tone] - RANK[b.tone] || (b.lane?.waiting ?? 0) - (a.lane?.waiting ?? 0),
  );
}

/** The one a page leads with: the troubled subscription that grows fastest, because it is the one that will not wait. */
export function leadOf(troubles: readonly Trouble[]): Trouble | undefined {
  return troubles
    .filter((t) => t.lane !== undefined && t.lane.waiting !== null)
    .sort((a, b) => (b.lane?.growing ?? 0) - (a.lane?.growing ?? 0))
    .at(0);
}

/** One plain sentence for what a page opens with: "payments-b2 has not answered for 7 min". */
export function sentenceOf(t: Trouble): string {
  if (!t.lane) return t.sentence ?? `${t.name}: ${lowerFirst(t.fact)}`;
  const { waiting: depth, estimate, clock } = t.lane;
  const waiting =
    depth === null ? 'its backlog is unknown' : `${signed(estimate ? '≈' : undefined, count(depth))} waiting`;
  const words = clock?.words ?? '';
  if (words.startsWith('No ')) return `${t.name} has ${lowerFirst(words)}, ${waiting}`;
  if (words.startsWith('Growing')) return `${t.name} is ${lowerFirst(words)}, ${waiting}`;
  if (words === 'Stalled') return `${t.name} has stalled, ${waiting}`;
  return `${t.name}: ${lowerFirst(t.fact || words)}, ${waiting}`;
}

/** How a troubled subscription stands, in the words of what is wrong: its own state, or the alert that fires on it. */
export function stateOf(t: Trouble): string {
  const words = t.lane?.clock?.words ?? '';
  return t.lane?.clock?.loud || !t.fact ? words : t.fact;
}

/** The cause a page opens with: the worst trouble, a node before the queues that suffer from it. */
export function causeOf(troubles: readonly Trouble[]): Trouble | undefined {
  return troubles.find((t) => t.silent) ?? troubles.find((t) => t.tone !== 'quiet');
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
