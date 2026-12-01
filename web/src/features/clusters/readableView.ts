/**
 * The least scale the diagram opens at: below it the text of a box is too small to read at a glance. A diagram
 * larger than its frame opens at this scale from its start, says so, and is panned; `Fit` shows all of it.
 */
export const READABLE = 0.85;
export const FIT_PAD = 24;

/** Where and how large the diagram opens in a frame: at least READABLE, centred when it all fits, else from its start. */
export function readableView(width: number, height: number, bounds: { width: number; height: number }) {
  const room = { width: width - 2 * FIT_PAD, height: height - 2 * FIT_PAD };
  const fitAll = Math.min(room.width / bounds.width, room.height / bounds.height, 1);
  const zoom = Math.max(fitAll, READABLE);
  const fits = bounds.width * zoom <= room.width && bounds.height * zoom <= room.height;
  return {
    zoom,
    x: fits ? (width - bounds.width * zoom) / 2 : FIT_PAD,
    y: fits ? (height - bounds.height * zoom) / 2 : FIT_PAD,
    /** Whether the whole diagram cannot be shown at a readable size, so it is panned. */
    cropped: fitAll < READABLE,
  };
}
