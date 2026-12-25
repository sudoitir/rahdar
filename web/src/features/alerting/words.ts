import type { ApiError } from '../../kernel/api/request.ts';
import { metricById } from '../../kernel/metrics/catalogue.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { heldOf } from '../../ui/held.ts';
import type { AlertDeliveryView, AlertRuleView, NotificationChannelView } from './api.ts';
import { comparatorSymbol, stateConditionLabel } from './severity.ts';
import { formatNumber } from '../../ui/number.ts';

/** Someone else changed it after this page read it, so nothing was changed. */
export const changedMeanwhile = (error: ApiError): boolean => !heldOf(error) && error.type.endsWith('stale-preview');

export function ruleCondition(rule: AlertRuleView): string {
  if (rule.kind === 'METRIC_THRESHOLD') {
    return `${rule.metric} ${comparatorSymbol(rule.comparator ?? '')} ${rule.threshold}`;
  }
  return stateConditionLabel(rule.stateCondition ?? '');
}

/** When a delivery went out, or what became of it. */
export function deliveryWhen(d: AlertDeliveryView): string {
  if (d.state === 'SENT') return absoluteLabel(d.deliveredAt);
  if (d.state === 'PENDING') return `next ${absoluteLabel(d.nextAttemptAt)}`;
  return 'gave up';
}

/** Why a channel cannot deliver yet, when its secret is missing. */
export function missingSecretHint(c: NotificationChannelView): string {
  if (c.hasSecret) return '';
  return c.kind === 'EMAIL' ? ' · no password' : ' · secret not set';
}

/** What an alert is about without the words its key adds: a subscription by its name, on whichever node. */
export function subjectWords(key: string): string {
  return key.replace(/^(?:node:[0-9a-f-]{36}\/)?subscription:/, '');
}

const DERIVED_WORDS: Readonly<Record<string, string>> = {
  oldestWaiting: 'seconds waited by the oldest message',
  ackRatePerConsumer: 'messages acknowledged per second by each consumer',
};
const COMPARED: Readonly<Record<string, string>> = {
  GT: 'More than',
  GTE: 'At least',
  LT: 'Fewer than',
  LTE: 'At most',
  EQ: 'Exactly',
  NE: 'Any number but',
};

/** What is counted, as a sentence goes on after the number. */
function metricWords(metric: string): string | undefined {
  const known = metricById(metric);
  if (!known) return DERIVED_WORDS[metric];
  return known.unit === 'per_second' ? known.description : known.label.toLowerCase();
}

/** What makes a rule fire as a sentence reads it: `More than 50,000 messages waiting`. */
export function conditionWords(rule: AlertRuleView): string {
  const words = metricWords(rule.metric ?? '');
  const compared = COMPARED[rule.comparator ?? ''];
  if (rule.kind !== 'METRIC_THRESHOLD' || !words || !compared || rule.threshold == null) return ruleCondition(rule);
  return `${compared} ${formatNumber(rule.threshold)} ${words}`;
}
