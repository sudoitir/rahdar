import type { ReactNode } from 'react';

import type { StateKind } from './state.ts';
import classes from './StateGlyph.module.css';

/**
 * A node's state as a shape, never as a colour alone: a filled disc serves, a ring stands by, a half-filled ring is
 * behind, two halves are split, a crossed square is down, a dashed ring is unmanaged and a diamond with a question mark
 * is not read yet. It is decoration (aria-hidden): the words always sit beside it, and every legend names it.
 */
export function StateGlyph({ kind, scale = 'md' }: Readonly<{ kind: StateKind; scale?: 'sm' | 'md' | 'lg' }>) {
  let shape: ReactNode;
  switch (kind) {
    case 'live':
      shape = <circle cx="8" cy="8" r="6" className={classes.fill} />;
      break;
    case 'standby':
      shape = <circle cx="8" cy="8" r="5.25" className={classes.line} />;
      break;
    case 'behind':
      shape = (
        <>
          <circle cx="8" cy="8" r="5.25" className={classes.line} />
          <path d="M8 2.75 A5.25 5.25 0 0 0 8 13.25 Z" className={classes.fill} />
        </>
      );
      break;
    case 'split':
      shape = (
        <>
          <path d="M6.6 2.5 A5.5 5.5 0 0 0 6.6 13.5 Z" className={classes.fill} />
          <path d="M9.4 2.5 A5.5 5.5 0 0 1 9.4 13.5 Z" className={classes.fill} />
        </>
      );
      break;
    case 'down':
      shape = (
        <>
          <rect x="2" y="2" width="12" height="12" rx="2.5" className={classes.line} />
          <path d="M5.5 5.5 l5 5 M10.5 5.5 l-5 5" className={classes.line} strokeLinecap="round" />
        </>
      );
      break;
    case 'unmanaged':
      shape = <circle cx="8" cy="8" r="5.25" className={classes.line} strokeDasharray="2.6 2.4" />;
      break;
    default:
      shape = (
        <>
          <path d="M8 1.5 L14.5 8 L8 14.5 L1.5 8 Z" className={classes.line} />
          <path
            d="M6.4 6.4 Q6.4 5 8 5 Q9.6 5 9.6 6.4 Q9.6 7.4 8 8 V9 M8 10.8 v0.1"
            className={classes.line}
            strokeLinecap="round"
          />
        </>
      );
  }
  return (
    <svg
      className={classes.glyph}
      data-kind={kind}
      data-scale={scale}
      viewBox="0 0 16 16"
      aria-hidden="true"
      focusable="false"
    >
      {shape}
    </svg>
  );
}
