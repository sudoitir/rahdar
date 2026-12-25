import { formatNumber } from '../../ui/number.ts';
import type { Activity, Rule, Trials } from './api.ts';

const DAY = 86_400_000;

/** What was counted: from when on, and whether there was more than that. */
export type Counted = Pick<Activity, 'since' | 'limited' | 'changes'>;

/** What one rule would have held of the latest changes. */
export type Tried = Counted &
  Trials['policies'][number] & {
    /** Whether the rule asks for a size, so that a change without one cannot be told. */
    sized: boolean;
  };

/** What the server said of the rule at `index` of those it was asked about. */
export function triedOf(trials: Trials, index: number, rule: Pick<Rule, 'minCount'>): Tried {
  const { since, limited, changes, policies } = trials;
  return { since, limited, changes, ...policies[index], sized: rule.minCount > 0 };
}

export const dayLabel = (iso: string) =>
  new Date(iso).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', timeZone: 'UTC' });

/** The records may start later, and of very many changes only the latest are counted. */
const isShort = ({ since, limited }: Counted, now: number) => limited || now - Date.parse(since) < 29.5 * DAY;

export const periodTitle = (counted: Counted, now: number) =>
  isShort(counted, now) ? `Since ${dayLabel(counted.since)}` : 'Last 30 days';

export const inPeriod = (counted: Counted, now: number) =>
  isShort(counted, now) ? `since ${dayLabel(counted.since)}` : 'in the last 30 days';

export const ofChanges = (held: number, { changes, limited }: Counted) =>
  `${held === 0 ? 'none' : formatNumber(held)} of ${limited ? 'the latest ' : ''}${formatNumber(changes)} ${
    changes === 1 ? 'change' : 'changes'
  }`;

/** Nothing is known to have been held, and something may have been: 0 would be a guess. */
export const isUnknown = ({ held, untold }: Tried) => held === 0 && untold > 0;

/** The number alone, for a row or a choice. */
export function heldText(tried: Tried): string {
  if (isUnknown(tried)) return 'Unknown';
  return tried.untold > 0 ? `At least ${formatNumber(tried.held)}` : formatNumber(tried.held);
}

const missing = ({ sized }: Tried) => (sized ? 'size was' : 'details were');

/** The whole answer in a sentence, and what is not in it. */
export function saidOf(tried: Tried, now: number): { said: string; more?: string } {
  const { held, untold, alwaysHeld, changes } = tried;
  const when = inPeriod(tried, now);
  if (changes === 0) return { said: `Nobody changed anything ${when}.` };
  const their = untold === 1 ? 'its' : 'their';
  const also =
    alwaysHeld === 0
      ? ''
      : alwaysHeld === 1
        ? '1 more changes approvals. That waits as soon as there is a policy.'
        : `${formatNumber(alwaysHeld)} more change approvals. Those wait as soon as there is a policy.`;
  const more = (own: string) => [own, also].filter(Boolean).join(' ') || undefined;
  if (isUnknown(tried)) {
    return {
      said: `Unknown for ${ofChanges(untold, tried)} ${when}.`,
      more: more(`${upper(their)} ${missing(tried)} not recorded.`),
    };
  }
  return {
    said: `Would have held ${untold > 0 ? 'at least ' : ''}${ofChanges(held, tried)} ${when}.`,
    more: more(
      untold > 0 ? `${formatNumber(untold)} more cannot be told: ${their} ${missing(tried)} not recorded.` : '',
    ),
  };
}

export const upper = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);
