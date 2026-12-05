// Geometry the home draws in code: the seeded threads of the pull-back, and the brand symbol's two blocks.

/** A small deterministic generator, so SSR and the client draw the same threads. */
function seeded(seed: number): () => number {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6d2b79f5) >>> 0;
    let t = s;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

export interface Thread {
  d: string;
  ours: boolean;
}

/** 36 roads on a 1000 x 600 canvas. Ours is the 19th and runs straight down the middle. */
export function threads(): Thread[] {
  const rnd = seeded(48213);
  const out: Thread[] = [];
  for (let i = 0; i < 36; i++) {
    const ours = i === 18;
    const x = ours ? 500 : 20 + (960 * i) / 35;
    const drift = ours ? 0 : (rnd() - 0.5) * 140;
    const y0 = -20;
    const y1 = 620;
    const bend = 180 + rnd() * 240;
    out.push({
      ours,
      d: ours
        ? 'M' + x + ' ' + y0 + ' V' + y1
        : 'M' + x + ' ' + y0 + ' V' + bend + ' C' + x + ' ' + (bend + 60) + ' ' + (x + drift) + ' ' + (bend + 40) + ' ' + (x + drift) + ' ' + (bend + 120) + ' V' + y1,
    });
  }
  return out;
}

/** The two subpaths of brand/rahdar-symbol-currentcolor.svg (viewBox 0 0 240 240). */
export const SYMBOL_BLOCKS = [
  'M0 90 A90 90 0 0 1 90 0 H240 V60 H150 A90 90 0 0 0 60 150 V240 H0 Z',
  'M105 240 V150 A45 45 0 0 1 150 105 H240 V150 A90 90 0 0 1 150 240 H105 Z',
];
