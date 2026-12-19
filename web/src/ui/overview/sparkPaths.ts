/** The drawing's own units: the width is a percentage of the slot, the height leaves room for the stroke. */
export const WIDTH = 100;
export const HEIGHT = 24;
const INSET = 3;

export interface SparkGeometry {
  /** The known runs, one subpath each, broken at every missing sample. */
  line: string;
  /** A known sample with no known neighbour, as a dot of its own. */
  dots: string;
  /** A faint run along the floor under every stretch of missing samples, so a gap reads as "no sample", not as blank. */
  gaps: string;
  /** Where sample `i` sits across the drawing, and where a value sits up it. */
  x: (i: number) => number;
  y: (value: number) => number;
}

/**
 * The line's runs, broken at every missing sample; a known sample with no known neighbour is a dot, because a sample
 * between two gaps is still a reading and a line that drops it reads as no data. Each stretch of missing samples gets
 * a run along the floor, half an interval past each side, so the reader sees where the samples are missing.
 */
export function sparkPaths(values: readonly (number | null)[]): SparkGeometry {
  const known = values.filter((v): v is number => v !== null);
  const min = Math.min(...known);
  const max = Math.max(...known);
  const span = max - min;
  const last = Math.max(1, values.length - 1);
  const x = (i: number) => Math.min(WIDTH, Math.max(0, (i / last) * WIDTH));
  const y = (v: number) => (span === 0 ? HEIGHT / 2 : INSET + (1 - (v - min) / span) * (HEIGHT - 2 * INSET));
  const at = (i: number, v: number) => `${x(i).toFixed(2)} ${y(v).toFixed(2)}`;
  const line: string[] = [];
  const dots: string[] = [];
  const gaps: string[] = [];
  let gapStart = -1;
  const floor = (HEIGHT - 1).toFixed(2);
  values.forEach((value, i) => {
    if (value === null) {
      if (gapStart < 0) gapStart = i;
      if (i === values.length - 1) gaps.push(`M${x(gapStart - 0.5).toFixed(2)} ${floor}H${x(i + 0.5).toFixed(2)}`);
      return;
    }
    if (gapStart >= 0) {
      gaps.push(`M${x(gapStart - 0.5).toFixed(2)} ${floor}H${x(i - 0.5).toFixed(2)}`);
      gapStart = -1;
    }
    const before = i > 0 ? values[i - 1] : null;
    const after = i < values.length - 1 ? values[i + 1] : null;
    if (before === null && after === null) dots.push(`M${at(i, value)}h0`);
    else line.push(`${before === null ? 'M' : 'L'}${at(i, value)}`);
  });
  return { line: line.join(''), dots: dots.join(''), gaps: gaps.join(''), x, y };
}
