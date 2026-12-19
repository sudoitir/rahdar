interface Layout {
  columns: number;
  spans: number[];
  rows: number;
  /** How many figures the last row holds, and how many of its tracks are left over. */
  lastCount: number;
  spare: number;
}

/**
 * The figures laid in rows of `columns` tracks, in order: a figure with a trend takes two tracks when `widen` and
 * there are two left in its row, otherwise one, so no row but the last ends short.
 */
function place(wide: readonly boolean[], columns: number, widen: boolean): Layout {
  const spans: number[] = [];
  let fill = 0;
  let rows = 1;
  let lastCount = 0;
  for (const isWide of wide) {
    if (fill === columns) {
      rows += 1;
      fill = 0;
      lastCount = 0;
    }
    const span = widen && isWide && columns - fill >= 2 ? 2 : 1;
    spans.push(span);
    fill += span;
    lastCount += 1;
  }
  return { columns, spans, rows, lastCount, spare: columns - fill };
}

/**
 * How a band of figures fills its width. One row when they fit, a figure with a trend taking two tracks when there is
 * room for it. Otherwise the fewest rows whose last row holds at least two figures (never one figure stretched across
 * the band), and of those the one whose last row is fullest; the last row's spare tracks go to its trend, or to its
 * last figure, so a row never ends in a hole. When no such layout exists, rows as even as the count allows. `columns`
 * may then exceed `maxColumns`: it counts tracks, and no row holds more than `maxColumns` figures.
 */
export function packBand(wide: readonly boolean[], maxColumns: number): { columns: number; spans: number[] } {
  const count = wide.length;
  if (count === 0) return { columns: 1, spans: [] };
  const max = Math.max(1, maxColumns);
  const widened = wide.filter(Boolean).length;
  if (count + widened <= max) return { columns: count + widened, spans: wide.map((w) => (w ? 2 : 1)) };
  if (count <= max) return { columns: count, spans: wide.map(() => 1) };

  let best: Layout | null = null;
  const better = (a: Layout, b: Layout | null) => {
    if (!b) return true;
    const aOk = a.lastCount >= 2;
    const bOk = b.lastCount >= 2;
    if (aOk !== bOk) return aOk;
    if (a.rows !== b.rows) return a.rows < b.rows;
    return a.spare < b.spare;
  };
  for (let columns = max; columns >= 1; columns -= 1) {
    for (const widen of [true, false]) {
      const layout = place(wide, columns, widen);
      if (better(layout, best)) best = layout;
    }
  }
  const chosen = best as Layout;
  // No layout leaves two figures in the last row (seven figures in rows of three): rows as even as the count allows,
  // each row's figures sharing its width, on as many tracks as the rows' counts have in common.
  if (chosen.lastCount < 2 && count > 1 && max > 1) return evenRows(count, max);
  const { columns, spans, lastCount, spare } = chosen;
  if (spare > 0) {
    const lastRowStart = count - lastCount;
    const trend = wide.findIndex((w, i) => w && i >= lastRowStart);
    spans[trend >= 0 ? trend : count - 1] += spare;
  }
  return { columns, spans };
}

const gcd = (a: number, b: number): number => (b === 0 ? a : gcd(b, a % b));

/** `count` figures in the fewest rows of at most `max`, the fuller rows first (7 in threes: 3, 2, 2). */
function evenRows(count: number, max: number): { columns: number; spans: number[] } {
  const rows = Math.ceil(count / max);
  const small = Math.floor(count / rows);
  const big = count % rows;
  const sizes = Array.from({ length: rows }, (_, i) => (i < big ? small + 1 : small));
  const columns = sizes.reduce((a, b) => (a * b) / gcd(a, b), 1);
  return { columns, spans: sizes.flatMap((size) => Array.from({ length: size }, () => columns / size)) };
}
