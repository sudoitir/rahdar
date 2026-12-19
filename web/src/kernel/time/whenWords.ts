import { agoWords } from '../updates/releases.ts';
import { clockLabel } from './time.ts';

/**
 * A moment as people read one: the time as the console writes it in a sentence (`clockLabel`: the clock today, with
 * the date on another day, in the display zone), then how long ago, the same wherever the console names one. A view
 * that shows it subscribes with `useDisplayZone()`.
 */
export function whenWords(iso: string | null | undefined, now: number = Date.now()): string | null {
  if (!iso) return null;
  const at = new Date(iso);
  if (Number.isNaN(at.getTime())) return null;
  return `${clockLabel(at.getTime(), now)} (${agoWords(Math.max(0, now - at.getTime()))})`;
}
