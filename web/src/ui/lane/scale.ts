/**
 * The one scale of every lane, on every screen: an amount reaches from the exit to its own mark, one step for every power
 * of ten.
 *
 * A queue holds anything from one message to millions, and a length in proportion shows 5 and 1,204 as the same sliver
 * beside 60,000. So the channel has six steps, 1 to 1,000,000, each ten times the one before it. The scale belongs to
 * the lane and not to the list it stands in, so one subscription has one fill wherever it is drawn.
 */
export const LANE_STEPS = ['1', '10', '100', '1k', '10k', '100k', '1M'] as const;

const STEPS = LANE_STEPS.length - 1;

const within = (value: number, min: number, max: number) => Math.min(max, Math.max(min, value));

/** How much of the channel an amount fills, from 0 to 1. One message is still a mark; nothing is nothing. */
export const fillOf = (waiting: number) => (waiting <= 0 ? 0 : within(Math.log10(waiting) / STEPS, 0.015, 1));

/** Whether the amount is past the last step: the lane is then drawn full and cut open at its start. */
export const overflows = (waiting: number) => waiting > 10 ** STEPS;

/** The heaviest road is 10,000 a second, the lightest 0.1. */
const ROAD_STEPS = 5;

const weightOf = (rate: number) => (rate <= 0 ? 0 : within((Math.log10(rate) + 1) / ROAD_STEPS, 0.08, 1));

/**
 * How heavy the two roads are, from 0 to 1. The busier one is on the scale and the other in proportion to it, so a
 * queue that gives out a third of what it takes in has a road out a third as heavy.
 */
export function roadsOf(arriving: number | null, leaving: number | null): { arriving: number; leaving: number } {
  const [a, b] = [arriving ?? 0, leaving ?? 0];
  const most = Math.max(a, b);
  if (most <= 0) return { arriving: 0, leaving: 0 };
  const weight = weightOf(most);
  return { arriving: (weight * a) / most, leaving: (weight * b) / most };
}
