import { actionWords } from '../../kernel/operations/words.ts';
import type { AlertDetailView, AuditEventView, BrokerEventView } from './api.ts';

/** How long before an alert its timeline starts: what changed just before is the first thing to look at. */
export const BEFORE_MS = 60 * 60 * 1000;

/** One thing that happened: when, what in words, who did it, and the words somebody wrote. */
export type Moment = Readonly<{
  key: string;
  at: string;
  /** `alert` is the alert's own start and end, `answer` what people did with it. */
  kind: 'alert' | 'answer' | 'change' | 'event';
  what: string;
  who?: string;
  note?: string;
  failed?: boolean;
  /** How often it happened in a row, when more than once. */
  times?: number;
}>;

const ANSWERS: Readonly<Record<string, string>> = {
  ACKNOWLEDGED: 'Acknowledged',
  RELEASED: 'Released',
  NOTE: 'Note',
};

/** Why it ended, when that was not its condition. */
export function endedWords(because: string | null | undefined): string {
  if (because === 'RULE_DISABLED') return 'Ended: its rule was disabled';
  if (because === 'RULE_DELETED') return 'Ended: its rule was deleted';
  return 'Ended';
}

/** `openbroker.consumer.slow` as an operator says it. */
export function eventWords(type: string): string {
  const words = type
    .replace(/^openbroker\./, '')
    .replaceAll(/[._-]+/g, ' ')
    .toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

const named = (name: string | null | undefined) => (name ? ` ${name}` : '');

/** The same thing done over and over is one line with a count, so it does not bury what else happened. */
function folded(moments: readonly Moment[]): Moment[] {
  const out: Moment[] = [];
  for (const m of moments) {
    const last = out.at(-1);
    const again =
      (m.kind === 'change' || m.kind === 'event') &&
      last?.kind === m.kind &&
      last.what === m.what &&
      last.who === m.who &&
      last.failed === m.failed;
    if (again) out[out.length - 1] = { ...last, times: (last.times ?? 1) + 1 };
    else out.push(m);
  }
  return out;
}

/** Whether an event is about the alert's subscription, or about no subscription at all, such as a node that stopped. */
const concerns = (event: BrokerEventView, subscription: string | null | undefined) =>
  !subscription ||
  (!event.destination && !event.routingName) ||
  event.destination === subscription ||
  event.routingName === subscription;

/** Everything around the alert, oldest first; two things of one moment keep the alert's own first. */
export function timeline(
  detail: AlertDetailView,
  changes: readonly AuditEventView[],
  events: readonly BrokerEventView[],
): Moment[] {
  const { alert, notes, subject } = detail;
  const moments: Moment[] = [
    { key: 'started', at: alert.startedAt, kind: 'alert', what: 'Started firing' },
    ...notes.map((n): Moment => ({
      key: `note-${n.id}`,
      at: n.at,
      kind: 'answer',
      what: ANSWERS[n.kind] ?? n.kind,
      who: n.author,
      note: n.text ?? undefined,
    })),
    ...changes
      // The alert's own answers are above, with their words.
      .filter((c) => !c.dryRun && c.targetType !== 'ALERT')
      .map((c): Moment => ({
        key: `change-${c.id}`,
        at: c.ts,
        kind: 'change',
        what: `${actionWords(c.action)}${named(c.targetName)}`,
        who: c.username ?? undefined,
        failed: c.outcome === 'FAILURE' || c.outcome === 'REFUSED',
      })),
    ...events
      .filter((e) => concerns(e, subject.subscription))
      .map((e): Moment => ({
        key: `event-${e.seq}`,
        at: e.occurredAt,
        kind: 'event',
        what: `${eventWords(e.type)}${named(e.destination ?? e.routingName ?? e.consumerName)}`,
        who: e.username ?? undefined,
      })),
  ];
  if (alert.resolvedAt) {
    moments.push({ key: 'ended', at: alert.resolvedAt, kind: 'alert', what: endedWords(alert.closedBecause) });
  }
  return folded(moments.sort((a, b) => Date.parse(a.at) - Date.parse(b.at)));
}
