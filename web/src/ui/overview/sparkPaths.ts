/** The drawing's own units: the width is a percentage of the slot, the height leaves room for the stroke. */
export const WIDTH = 100;
export const HEIGHT = 24;
const INSET = 3;

/**
 * The line's runs, one subpath each, broken at every missing sample; a known sample with no known neighbour is a
 * dot of its own, because a sample between two gaps is still a reading and a line that drops it reads as no data.
 */
export function sparkPaths(values: readonly (number | null)[]): { line: string; dots: string } {
  const known = values.filter((v): v is number => v !== null);
  const min = Math.min(...known);
  const max = Math.max(...known);
  const span = max - min;
  const last = Math.max(1, values.length - 1);
  const x = (i: number) => ((i / last) * WIDTH).toFixed(2);
  const y = (v: number) => (span === 0 ? HEIGHT / 2 : INSET + (1 - (v - min) / span) * (HEIGHT - 2 * INSET)).toFixed(2);
  const line: string[] = [];
  const dots: string[] = [];
  values.forEach((value, i) => {
    if (value === null) return;
    const before = i > 0 ? values[i - 1] : null;
    const after = i < values.length - 1 ? values[i + 1] : null;
    if (before === null && after === null) dots.push(`M${x(i)} ${y(value)}h0`);
    else line.push(`${before === null ? 'M' : 'L'}${x(i)} ${y(value)}`);
  });
  return { line: line.join(''), dots: dots.join('') };
}
