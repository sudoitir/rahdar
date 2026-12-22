/** The mark's corner: a bend of 90 on a tile of 240. */
const BEND = 0.375;

/** The channel: round where the mark is round (start and top, end and bottom), square at the other two corners. */
export function channelPath(x: number, w: number, h: number, bend = h * BEND): string {
  const r = Math.min(bend, w / 2);
  return `M${x} ${r}A${r} ${r} 0 0 1 ${x + r} 0H${x + w}V${h - r}A${r} ${r} 0 0 1 ${x + w - r} ${h}H${x}Z`;
}
