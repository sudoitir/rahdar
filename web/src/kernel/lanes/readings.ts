import type { components } from '../api/schema.d.ts';
import type { LaneReading, LaneTone } from '../../ui/lane/Lane.tsx';
import { formatNumber, formatTenths } from '../../ui/number.ts';

type Schemas = components['schemas'];
export type SubscriptionHealth = Schemas['ConsumerHealthView'];

/**
 * One subscription as a lane reads it, whichever read it came from. Null is what nobody could read or the system does
 * not report, and is never drawn or said as 0.
 */
export interface Stand {
  /** The id of its kind. */
  kind: string;
  waiting: number | null;
  consumers: number;
  paused: boolean;
  /** The consumer-health verdict; undefined where nobody judged it. */
  verdict?: string;
  arriving: number | null;
  leaving: number | null;
  /** How fast the backlog changes, a second. */
  net: number | null;
  drainEtaSeconds: number | null;
  /** What the broker sends here, for one that nobody is meant to consume. */
  holds?: SubscriptionHealth['holds'];
  /** The dead letters of the last day; null where that is not known. */
  newDeadLetters?: number | null;
  /** Whether a node could not be counted, so that there may be more. */
  newDeadLettersAtLeast?: boolean | null;
}

export const count = formatNumber;
/** 214.6, 0.3 and 1,202: one decimal while it says something. */
export const rate = (value: number) => (value >= 1_000 ? formatNumber(Math.round(value)) : formatTenths(value));

/** @deprecated The data says it: a rate that is not reported is null. The subscriptions list still asks by system. */
export const reportsRates = (systemId: string | undefined) => systemId === 'artemis' || systemId === 'activemq';

/**
 * Words that begin a sentence, as they go on after a name. Only an ordinary word loses its capital: "DLQ", "Page.Views"
 * and "TLS" are names, and keep every letter.
 */
export const lowerFirst = (words: string) =>
  /^[A-Z][a-z]*(-[a-z]+)*(?=$|[\s,;:])/.test(words) ? words.charAt(0).toLowerCase() + words.slice(1) : words;

/** "14 min", "3 h 20 min", "2 d": how long, in the largest unit that still helps. */
export function duration(seconds: number): string {
  const minutes = Math.max(1, Math.round(seconds / 60));
  if (minutes < 60) return `${minutes} min`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return minutes % 60 === 0 ? `${hours} h` : `${hours} h ${minutes % 60} min`;
  return `${Math.round(hours / 24)} d`;
}

/** What consumer health says of one subscription. */
export const standOf = (h: SubscriptionHealth): Stand => ({
  kind: h.kind,
  waiting: h.depth,
  consumers: h.consumers,
  paused: h.paused,
  verdict: h.verdict,
  arriving: h.addRate ?? null,
  leaving: h.ackRate ?? null,
  // A system that reports no rates still has a backlog with a history.
  net: h.netRate ?? h.depthSlopePerSecond ?? null,
  drainEtaSeconds: h.drainEtaSeconds ?? null,
  holds: h.holds,
  newDeadLetters: h.newDeadLetters,
  newDeadLettersAtLeast: h.newDeadLettersAtLeast,
});

/** The same from the estate's own lists. */
export const standOfRow = (row: Schemas['TroubledSubscription'] | Schemas['TopBacklog']): Stand => ({
  kind: row.kind,
  waiting: row.backlog.value ?? null,
  consumers: row.consumers,
  paused: row.standing?.paused ?? false,
  verdict: row.standing?.verdict,
  arriving: row.standing?.arriving ?? null,
  leaving: row.standing?.leaving ?? null,
  net: row.standing?.net ?? null,
  drainEtaSeconds: row.standing?.drainEtaSeconds ?? null,
  holds: row.standing?.holds,
  newDeadLetters: row.standing?.newDeadLetters,
  newDeadLettersAtLeast: row.standing?.newDeadLettersAtLeast,
});

/** The verdicts of a backlog nobody takes from: the ones the server calls stalled. */
const UNATTENDED = new Set(['NO_CONSUMERS', 'STALLED']);

/** Whether messages wait and nobody takes them. Growing a little is not trouble; what the operator set an alert on is. */
export const unattended = (s: Stand) => UNATTENDED.has(s.verdict ?? '') && s.waiting !== null && s.waiting > 0;

/** Whether new dead letters came to a queue nobody is meant to consume. */
export const deadLettersArrive = (s: Stand) => s.verdict === 'DEAD_LETTERS_ARRIVING';

/** What the server counts a cluster as needing attention for. */
export const inTrouble = (s: Stand) => unattended(s) || deadLettersArrive(s);

/** `alerting` holds the subject keys of the alerts that fire. */
export function toneOf(h: SubscriptionHealth, alerting: ReadonlySet<string>): LaneTone {
  const path = h.subscription.slice(h.subscription.indexOf('/') + 1);
  if ([h.name, `subscription:${h.name}`, `subscription:${path}`].some((key) => alerting.has(key))) return 'warning';
  return inTrouble(standOf(h)) ? 'warning' : 'quiet';
}

export interface DrainClock {
  words: string;
  /** What the words say, for what goes on to say more; undefined for a state that no sentence is made of. */
  state?: 'paused' | 'deserted' | 'dead-letters' | 'stalled' | 'growing';
  /** Whether it says something the operator would act on or wait for; the rest is dimmed. */
  loud: boolean;
}

/** Whether it reads a log, which keeps its records: with no lag it has caught up, and nothing is empty. */
const readsLog = (h: Pick<SubscriptionHealth, 'kind'>) => h.kind.startsWith('kafka.');

/** Kafka's groups have members; everything else has consumers. */
export const consumerNoun = (h: Pick<SubscriptionHealth, 'kind'>) => (readsLog(h) ? 'member' : 'consumer');

/** Below this many messages a second a backlog holds still. */
const STILL = 0.05;

/** How a subscription stands, and when its backlog will be gone, in words. */
export function clockOf(s: Stand): DrainClock {
  if (s.paused) return { words: 'Paused', state: 'paused', loud: true };
  // A group that never committed on some partition: nothing is known to wait, which is not having caught up.
  if (s.waiting === 0 && readsLog(s) && s.verdict === 'INSUFFICIENT_DATA') return { words: 'Unknown', loud: false };
  if (s.waiting === 0) return { words: readsLog(s) ? 'Caught up' : 'Empty', loud: false };
  if (s.consumers === 0) return withoutConsumers(s);
  if (s.verdict === 'STALLED') return { words: 'Stalled', state: 'stalled', loud: true };
  const { net } = s;
  if (net === null) return { words: 'Unknown', loud: false };
  if (net >= STILL) return { words: `Growing ${perSecond(net)}`, state: 'growing', loud: true };
  if (s.drainEtaSeconds !== null) return { words: `Clears in ${duration(s.drainEtaSeconds)}`, loud: true };
  if (net <= -STILL) return { words: `Falling ${perSecond(-net)}`, loud: false };
  return { words: 'Steady', loud: false };
}

/** That nobody consumes it is the news, unless the server says that nobody is meant to. */
function withoutConsumers(s: Stand): DrainClock {
  if (deadLettersArrive(s)) return { words: 'New dead letters', state: 'dead-letters', loud: true };
  // An operator said so, of a queue the broker sends nothing special to.
  if (s.verdict === 'NO_CONSUMERS_EXPECTED' && !s.holds) return { words: 'None expected', loud: false };
  if (!s.holds || s.verdict === 'NO_CONSUMERS') {
    return { words: `No ${consumerNoun(s)}s`, state: 'deserted', loud: true };
  }
  return { words: s.holds === 'EXPIRED' ? 'Expired' : 'Dead letters', loud: false };
}

const perSecond = (net: number) => `${net >= 10 ? count(Math.round(net)) : rate(net)}/s`;

export const drainClock = (h: SubscriptionHealth): DrainClock => clockOf(standOf(h));

export function readingOf(s: Stand, tone: LaneTone): LaneReading {
  let exit: LaneReading['exit'] = 'open';
  if (s.paused) exit = 'paused';
  else if (s.consumers === 0) exit = 'cut';
  return { waiting: s.waiting, arriving: s.arriving, leaving: s.leaving, exit, tone };
}

/** The system's id is no longer read: a rate the system does not report is null in what the server gives. */
export const laneOf = (
  h: SubscriptionHealth,
  _systemId: string | undefined,
  alerting: ReadonlySet<string>,
): LaneReading => readingOf(standOf(h), toneOf(h, alerting));

/**
 * What stands before a figure that is not exact: "≥" when only some nodes were counted, "≈" when the system estimates.
 * A floor is said before an estimate, because it can be wrong by any amount.
 */
export function signOf({
  estimate = false,
  partial = false,
}: {
  estimate?: boolean;
  partial?: boolean;
}): '≥' | '≈' | undefined {
  if (partial) return '≥';
  return estimate ? '≈' : undefined;
}

/** A figure with its sign, which never leaves it. */
export const signed = (sign: string | undefined, figure: string) => (sign ? `${sign}\u00a0${figure}` : figure);

/**
 * What stands at the end of a line of rates that leave out a node: its last value as a floor. Undefined where the chart
 * says it best itself: a whole rate, or a line that ended before the window did.
 */
export function floorEnd(values: readonly (number | null)[], partial: boolean): string | undefined {
  const last = values
    .slice(-2)
    .filter((v) => v !== null)
    .at(-1);
  return partial && last != null ? signed('≥', rate(last)) : undefined;
}

/** The lane in words, for a reader who does not see it. */
export function laneWords(r: LaneReading, { rates = true }: { rates?: boolean } = {}): string {
  const waiting = r.waiting === null ? 'how much waits is unknown' : `${count(r.waiting)} waiting`;
  let arriving = r.arriving === null ? 'rates not reported' : `${rate(r.arriving)} a second in`;
  let leaving = r.leaving === null ? '' : `${rate(r.leaving)} a second out`;
  if (!rates) arriving = leaving = '';
  if (r.exit === 'cut') leaving = 'nothing consuming';
  if (r.exit === 'paused') leaving = 'paused';
  return [arriving, waiting, leaving].filter(Boolean).join(', ');
}
