import {
  clockOf,
  inTrouble,
  readingOf,
  standOf,
  type DrainClock,
  type Stand,
  type SubscriptionHealth,
} from '../../kernel/lanes/readings.ts';
import { firesOn } from '../../kernel/lanes/alerts.ts';
import type { FiringAlert } from '../../kernel/lanes/api.ts';
import type { LaneReading } from '../../ui/lane/Lane.tsx';
import type { SubscriptionView } from './api.ts';

/** How one subscription stands: its lane, and in words. */
export interface Standing {
  reading: LaneReading;
  clock: DrainClock;
}

/** The alerts firing on a subscription, whether the rule names it or gives its whole path. */
export const alertsOn = (s: SubscriptionView, firing: readonly FiringAlert[]): FiringAlert[] =>
  firing.filter((a) => firesOn(a, s.name, s.id));

/** A pause that holds on some nodes and not on others is not the same as one that holds. */
function pauseWords(s: SubscriptionView): string {
  return s.perNode.every((n) => n.paused) ? 'Paused' : 'Paused on some nodes';
}

/**
 * How a subscription stands. What waits, who consumes and whether it is paused are the listing's, which also says when
 * it does not know; the rates and the verdict are consumer health's, null where nobody could read them.
 */
export function standingOf(
  s: SubscriptionView,
  health: SubscriptionHealth | undefined,
  {
    alerting = false,
    asked = true,
  }: {
    alerting?: boolean;
    /** Consumer health has answered, so one it does not hold is unknown and not on its way. */
    asked?: boolean;
  } = {},
): Standing {
  const listed = {
    kind: s.kind,
    waiting: s.backlog.value ?? null,
    consumers: s.totalConsumerCount,
    paused: s.paused,
  };
  const stand: Stand = health
    ? { ...standOf(health), ...listed }
    : { ...listed, arriving: null, leaving: null, net: null, drainEtaSeconds: null };
  // Where nobody judged it, the listing alone still shows that messages wait and nobody is there.
  const deserted = !health && !stand.paused && stand.consumers === 0 && (stand.waiting ?? 0) > 0;
  const reading = readingOf(stand, alerting || deserted || inTrouble(stand) ? 'warning' : 'quiet');
  if (s.paused) return { reading, clock: { words: pauseWords(s), state: 'paused', loud: true } };
  const clock = clockOf(stand);
  return { reading, clock: !health && !asked && clock.words === 'Unknown' ? { words: '', loud: false } : clock };
}
