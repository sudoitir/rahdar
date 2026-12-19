/**
 * How a band of figures fills its width. One row when they fit, a figure with a trend taking two tracks when there is
 * room for it; otherwise rows as even as the count allows, and the last row's spare tracks go to its trend, or to its
 * last figure, so a row never ends in a hole or an orphan.
 */
export function packBand(wide: readonly boolean[], maxColumns: number): { columns: number; spans: number[] } {
  const count = wide.length;
  if (count === 0) return { columns: 1, spans: [] };
  const max = Math.max(1, maxColumns);
  const widened = wide.filter(Boolean).length;
  if (count + widened <= max) return { columns: count + widened, spans: wide.map((w) => (w ? 2 : 1)) };
  if (count <= max) return { columns: count, spans: wide.map(() => 1) };
  const rows = Math.ceil(count / max);
  const columns = Math.ceil(count / rows);
  const spans = wide.map(() => 1);
  const lastRowStart = (rows - 1) * columns;
  const spare = columns - (count - lastRowStart);
  if (spare > 0) {
    const trend = wide.findIndex((w, i) => w && i >= lastRowStart);
    spans[trend >= 0 ? trend : count - 1] += spare;
  }
  return { columns, spans };
}
