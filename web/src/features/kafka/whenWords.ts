import { agoWords } from '../../kernel/updates/releases.ts';

const FORMAT = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

/** A moment as people read one: the date and time, then how long ago, the same wherever the console names one. */
export function whenWords(iso: string | null | undefined, now: number = Date.now()): string | null {
  if (!iso) return null;
  const at = new Date(iso);
  if (Number.isNaN(at.getTime())) return null;
  return `${FORMAT.format(at)} (${agoWords(Math.max(0, now - at.getTime()))})`;
}
