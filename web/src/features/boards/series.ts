import { bucketGrid } from '../../kernel/metrics/axis.ts';
import type { QueriedSeries, SeriesAnswer } from './api.ts';

/** `PT1M`, `PT1H30M`, `PT24H`: a bucket's width as the server writes it, in seconds. */
export function secondsOf(step: string): number {
  const [, days, hours, minutes, seconds] =
    /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$/.exec(step) ?? [];
  return Number(days ?? 0) * 86_400 + Number(hours ?? 0) * 3_600 + Number(minutes ?? 0) * 60 + Number(seconds ?? 0);
}

export interface Line {
  key: string;
  /** The subscription or the cluster it is; empty for a total. */
  name: string;
  /** The cluster a subscription is in. */
  place?: string;
  values: (number | null)[];
  before?: (number | null)[];
  last: number | null;
  series: QueriedSeries;
}

export const keyOf = (s: QueriedSeries) =>
  [s.cluster?.id, s.subscription?.within, s.subscription?.name].map((part) => part ?? '').join('/');

/** A group with the topic it reads, a queue with its virtual host unless that is the default one. */
const wordsOf = ({ name, within }: NonNullable<QueriedSeries['subscription']>) =>
  within && within !== '/' ? `${name} · ${within}` : name;

/** The mean of the values there are. */
export function meanOf(values: readonly (number | null)[]): number | null {
  const known = values.filter((v): v is number => v !== null);
  return known.length > 0 ? known.reduce((sum, v) => sum + v, 0) / known.length : null;
}

/** An answer on its grid: when each bucket ends, and every series' value in it, null where nobody sampled. */
export function linesOf(answer: SeriesAnswer): { ends: number[]; from: number; to: number; lines: Line[] } {
  const [from, to] = [Date.parse(answer.from), Date.parse(answer.to)];
  const step = secondsOf(answer.step);
  // The bucket that is open at the start is in the answer too.
  const grid = bucketGrid(Math.floor(from / (step * 1_000)) * step * 1_000, to, step);
  const onGrid = (points: QueriedSeries['points']) => {
    const at = new Map(points.map((p) => [Date.parse(p.ts), p.value]));
    return grid.map((ms) => at.get(ms) ?? null);
  };
  return {
    from,
    to,
    // The bucket still open at the end is known up to the end.
    ends: grid.map((ms) => Math.min(ms + step * 1_000, to)),
    lines: answer.series.map((s) => {
      const values = onGrid(s.points);
      return {
        key: keyOf(s),
        name: s.subscription ? wordsOf(s.subscription) : (s.cluster?.name ?? ''),
        place: s.subscription ? s.cluster?.name : undefined,
        values,
        before: s.before ? onGrid(s.before) : undefined,
        // What it is now, unless it stopped: one bucket late is not stopped.
        last: values.at(-1) ?? values.at(-2) ?? null,
        series: s,
      };
    }),
  };
}

/** How many hues there are. */
const HUES = 5;

/**
 * A hue for each key: one that has a hue keeps it, a new one takes the one it is known by, or else the first that is
 * free, and past the fifth there is none. So a line does not change its colour when another overtakes it, and a cluster
 * has the same one in every chart of a board.
 */
export function huesOf(
  held: Readonly<Record<string, number>>,
  keys: readonly string[],
  /** Where each key stands in an order that every chart shares; -1 for one that has none. */
  placeOf: (key: string) => number = () => -1,
): Record<string, number> {
  const next: Record<string, number> = {};
  for (const key of keys) if (held[key]) next[key] = held[key];
  for (const key of keys) {
    const place = placeOf(key);
    const known = (place % HUES) + 1;
    if (!next[key] && place >= 0 && !Object.values(next).includes(known)) next[key] = known;
  }
  const free = Array.from({ length: HUES }, (_, i) => i + 1).filter((hue) => !Object.values(next).includes(hue));
  for (const key of keys) {
    if (next[key]) continue;
    const hue = free.shift();
    if (hue) next[key] = hue;
  }
  return next;
}

const cell = (text: string) => {
  // A spreadsheet runs a cell that begins like a formula.
  const safe = /^[=+\-@\t\r]/.test(text) ? `'${text}` : text;
  return /[",\n\r]/.test(safe) ? `"${safe.replaceAll('"', '""')}"` : safe;
};

/** A row for each moment and a column for each line. */
export function csvOf(answer: SeriesAnswer, total: string): string {
  const { ends, lines } = linesOf(answer);
  const names = lines.map((l) => (l.place ? `${l.name} (${l.place})` : l.name || total));
  const rows = ends.map((ms, i) => [new Date(ms).toISOString(), ...lines.map((l) => String(l.values[i] ?? ''))]);
  return [['time', ...names].map(cell).join(','), ...rows.map((row) => row.join(','))].join('\r\n') + '\r\n';
}
