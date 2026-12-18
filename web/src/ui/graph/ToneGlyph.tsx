import type { ReactNode } from 'react';

import type { Tone } from './state.ts';
import classes from './ToneGlyph.module.css';

/**
 * A group's or a link's tone as a shape: a ringed tick is healthy, a triangle is degraded, an octagon is critical and a
 * dashed ring with a question mark is not fully read. Decoration (aria-hidden): its words are always beside it.
 */
export function ToneGlyph({ tone, scale = 'md' }: Readonly<{ tone: Tone; scale?: 'sm' | 'md' }>) {
  let shape: ReactNode;
  if (tone === 'ok') {
    shape = (
      <>
        <circle cx="8" cy="8" r="6.2" className={classes.line} />
        <path d="M5 8.2 l2.2 2.2 L11 6" className={classes.line} />
      </>
    );
  } else if (tone === 'warn') {
    shape = (
      <>
        <path d="M8 2 L14.5 13.5 H1.5 Z" className={classes.line} />
        <path d="M8 6.5 V9.5 M8 11.6 v0.1" className={classes.line} />
      </>
    );
  } else if (tone === 'danger') {
    shape = (
      <>
        <path d="M5.2 1.8 H10.8 L14.2 5.2 V10.8 L10.8 14.2 H5.2 L1.8 10.8 V5.2 Z" className={classes.line} />
        <path d="M8 4.8 V8.6 M8 10.6 v0.1" className={classes.line} />
      </>
    );
  } else {
    shape = (
      <>
        <circle cx="8" cy="8" r="6.2" className={classes.line} strokeDasharray="2.4 2" />
        <path d="M6.4 6.6 Q6.4 5.2 8 5.2 Q9.6 5.2 9.6 6.6 Q9.6 7.6 8 8.2 V9 M8 10.6 v0.1" className={classes.line} />
      </>
    );
  }
  return (
    <svg
      className={classes.glyph}
      data-tone={tone}
      data-scale={scale}
      viewBox="0 0 16 16"
      aria-hidden="true"
      focusable="false"
    >
      {shape}
    </svg>
  );
}
