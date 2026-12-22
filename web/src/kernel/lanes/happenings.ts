import type { LaneTone } from '../../ui/lane/Lane.tsx';
import { subjectOf } from './alerts.ts';
import type { FiringAlert } from './api.ts';
import { isOutage, type SilentNode } from './trouble.ts';

/** One thing that happened: a node went silent, an alert began, a broker said something, or a person changed something. */
export interface Happening {
  id: string;
  at: number;
  kind: 'outage' | 'alert' | 'event' | 'change';
  tone: LaneTone;
  /** What it happened to. */
  subject: string;
  /** What happened, read after the subject: "stopped answering". */
  what: string;
  /** Said in the tone after it when a change did not wholly succeed. */
  outcome?: string;
  /** Who did it. */
  actor?: string;
  clusterName?: string;
  to: string;
  search?: Record<string, string | number>;
}

/** A change or an event as either overview gives it, before it is put in words. */
export interface Change {
  id: string;
  at: string;
  /** `event` for what a broker or a rule reports; a change is a person's. */
  kind?: 'event' | 'change';
  /** The audit's own name of the action, "PAUSE_SUBSCRIPTION" or "queue.purge". */
  action?: string | null;
  subject?: string | null;
  /** The server's own words, for what has no action and subject of its own. */
  words?: string;
  actor?: string | null;
  outcome?: string | null;
  clusterName?: string;
  to: string;
  search?: Record<string, string | number>;
}

/** The actions an operator takes most, as they read after what they were done to. */
const DONE: Record<string, string> = {
  PAUSE_SUBSCRIPTION: 'paused',
  RESUME_SUBSCRIPTION: 'resumed',
  CREATE_SUBSCRIPTION: 'created',
  DELETE_SUBSCRIPTION: 'deleted',
  PURGE_SUBSCRIPTION: 'purged',
  MOVE_MESSAGES: 'messages moved',
  RETRY_MESSAGES: 'messages retried',
  DELETE_MESSAGES: 'messages deleted',
  UPDATE_TOPIC_CONFIG: 'settings changed',
  UPDATE_ALERT_RULE: 'alert rule changed',
  DELETE_GROUP: 'group deleted',
};

/** Every ending but a success, which is the usual one. */
const OUTCOME: Record<string, { words: string; tone: LaneTone }> = {
  FAILURE: { words: 'failed', tone: 'danger' },
  FAILED: { words: 'failed', tone: 'danger' },
  REFUSED: { words: 'refused', tone: 'danger' },
  PARTIAL: { words: 'in part', tone: 'warning' },
  IN_DOUBT: { words: 'outcome unknown', tone: 'warning' },
  PENDING: { words: 'pending', tone: 'quiet' },
};

const lowerFirst = (words: string) => words.charAt(0).toLowerCase() + words.slice(1);
const plain = (action: string) => action.replaceAll(/[._-]+/g, ' ').toLowerCase();

function wordsOf({ action, subject, words }: Change): { subject: string; what: string } {
  if (action && subject) return { subject, what: DONE[action] ?? plain(action) };
  const said = words ?? plain(action ?? 'change');
  return { subject: said.charAt(0).toUpperCase() + said.slice(1), what: '' };
}

/** A cluster of the page: what its alerts are named by. */
export interface HappeningCluster {
  id: string;
  /** Said at the end of a line, on a page that spans clusters. */
  label?: string;
  silentNodes: readonly SilentNode[];
  nodeNames?: ReadonlyMap<string, string>;
}

/** What happened, newest first. An alert that a silent node set off is the silence itself, so the two are one line. */
export function happeningsOf({
  alerts,
  changes,
  clusters,
}: {
  alerts: readonly FiringAlert[];
  changes: readonly Change[];
  clusters: readonly HappeningCluster[];
}): Happening[] {
  const silences = clusters.flatMap((c) =>
    c.silentNodes
      .filter((n) => n.since)
      .map((n): Happening => ({
        id: `node:${n.id}`,
        at: Date.parse(n.since!),
        kind: 'outage',
        tone: 'danger',
        subject: n.name,
        // A lower bound is when it was found, not when it began.
        what: n.sinceKind === 'EXACT' ? 'stopped answering' : 'found not answering',
        clusterName: c.label,
        to: `/clusters/${c.id}/topology`,
      })),
  );
  const alerted = alerts.flatMap((a): Happening[] => {
    const cluster = clusters.find((c) => c.id === a.clusterId);
    const { node, subscription, other } = subjectOf(a);
    const silent = cluster?.silentNodes.find((n) => n.id === node);
    if (!subscription && silent?.since && isOutage(a, silent)) return [];
    const name = subscription ?? silent?.name ?? cluster?.nodeNames?.get(node ?? '') ?? other;
    return [
      {
        id: `alert:${a.seq}`,
        at: Date.parse(a.startedAt),
        kind: 'alert',
        tone: a.severity.toUpperCase() === 'CRITICAL' ? 'danger' : 'warning',
        subject: name ?? a.ruleName,
        what: name ? lowerFirst(a.ruleName) : 'began to fire',
        clusterName: cluster?.label,
        to: a.clusterId ? `/clusters/${a.clusterId}/alerts` : '/alerts',
      },
    ];
  });
  const changed = changes.map((c): Happening => {
    const outcome = OUTCOME[c.outcome ?? ''];
    return {
      id: `change:${c.id}`,
      at: Date.parse(c.at),
      kind: c.kind ?? 'change',
      tone: outcome?.tone ?? 'quiet',
      ...wordsOf(c),
      outcome: outcome?.words,
      actor: c.actor || undefined,
      clusterName: c.clusterName,
      to: c.to,
      search: c.search,
    };
  });
  return [...silences, ...alerted, ...changed].sort((a, b) => b.at - a.at);
}
