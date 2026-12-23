import { formatNumber } from '../../ui/number.ts';

/** What an operator may say of a subscription that nobody consumes. */
export type Answer = 'limit' | 'never' | 'settings';

/** What a mark says of a subscription that nobody consumes. */
export const markWords = ({ quietUpTo }: { quietUpTo: number }) =>
  quietUpTo === 0 ? 'Always a problem' : `Fine up to ${formatNumber(quietUpTo)}`;

const STEPS = [1, 2, 5, 10];

/** A round number with room above what waits now, so that a queue at rest does not cross it the same day. */
export function suggestedLimit(waiting: number | null | undefined): number {
  const room = Math.max(100, (waiting ?? 0) * 2);
  const power = 10 ** Math.floor(Math.log10(room));
  return (STEPS.find((step) => step * power >= room) ?? 10) * power;
}

/** The answer a mark stands for; without one, what the menu entry offers. */
export const answerOf = (mark: { quietUpTo: number } | null | undefined): Answer =>
  mark && mark.quietUpTo === 0 ? 'never' : 'limit';
