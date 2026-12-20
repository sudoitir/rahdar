import { formatCount, formatExact, formatRate } from '../../kernel/metrics/axis.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Measure = components['schemas']['Measure'];

/** Below this a count is written in full; from it, compact ("1.2M") with the exact figure left to a title. */
const COMPACT_FROM = 100_000;

/** The word a figure takes when its system does not apply or does not report it: a fact, not an absence. */
export const NOT_APPLICABLE = 'Not applicable';
export const notReported = (system: string) => `Not reported by ${system}`;

/** A whole count: exact with grouping below 100,000, compact from there. */
export function count(n: number): string {
  return Math.abs(n) < COMPACT_FROM ? formatExact(n) : formatCount(n);
}

/** The exact figure, for a `title` and for the text a screen reader reads beside a compact one. */
export function exact(n: number): string {
  return formatExact(n);
}

/** A rate of messages. */
export function rate(n: number): string {
  return `${formatRate(n)} msg/s`;
}

export interface MeasureText {
  /** What the cell shows: "1 204", "≈ 1.2M" or "Unavailable". */
  text: string;
  /** Why it is an estimate or unavailable; shown and read beside the figure. */
  note?: string;
  accuracy: Measure['accuracy'];
}

/**
 * A figure that may be an estimate or unreadable. An estimate is marked "≈" and carries "Estimate: <reason>";
 * an unavailable one reads "Unavailable" with its reason, never 0.
 */
export function measure(m: Measure): MeasureText {
  if (m.accuracy === 'UNAVAILABLE' || m.value == null) {
    return { text: 'Unavailable', ...(m.reason ? { note: m.reason } : {}), accuracy: 'UNAVAILABLE' };
  }
  if (m.accuracy === 'ESTIMATE') {
    return {
      text: `≈ ${count(m.value)}`,
      note: m.reason && /^estimat/i.test(m.reason) ? m.reason : `Estimate: ${m.reason ?? 'this figure is not exact.'}`,
      accuracy: 'ESTIMATE',
    };
  }
  return { text: count(m.value), accuracy: 'EXACT' };
}

/**
 * A figure as a table cell or a tile shows it: the number, "Unavailable", or, where the system does not report it,
 * the sentence the server gave ("Not reported by Kafka"), which is a fact and not an absence.
 */
export function measureWords(m: Measure): MeasureText {
  if ((m.accuracy === 'UNAVAILABLE' || m.value == null) && m.reason?.startsWith('Not reported')) {
    return { text: m.reason.replace(/\.$/, ''), accuracy: 'UNAVAILABLE' };
  }
  return measure(m);
}

/** Below this share a change reads as no change. */
const UNCHANGED_UNDER = 0.005;

/** A change as a fraction of the earlier value (0.18 is 18% more): "up 18%", "down 3%", "unchanged". */
export function change(fraction: number): string {
  if (!Number.isFinite(fraction) || Math.abs(fraction) < UNCHANGED_UNDER) return 'unchanged';
  const percent = Math.round(Math.abs(fraction) * 100);
  return `${fraction > 0 ? 'up' : 'down'} ${percent}%`;
}

/** A difference with its sign, for a delta: "+310", "−4.2K", "0". */
export function signed(n: number): string {
  if (n === 0) return '0';
  return `${n > 0 ? '+' : '−'}${count(Math.abs(n))}`;
}

/** An audited action as words: "MOVE_MESSAGES" and "message.transfer" read "Move messages" and "Message transfer". */
export function actionWords(action: string): string {
  const words = action.replaceAll(/[._]+/g, ' ').trim().toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}
