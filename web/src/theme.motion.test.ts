import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

/** The style sheet, read from the project root where the tests run. */
const css = readFileSync('src/theme.css', 'utf8');

/** The text of the reduced-motion block: from its media query to the block's closing brace. */
function reducedMotionBlock(): string {
  const start = css.indexOf('@media (prefers-reduced-motion: reduce) {');
  let depth = 0;
  for (let i = css.indexOf('{', start); i < css.length; i += 1) {
    if (css[i] === '{') depth += 1;
    if (css[i] === '}' && --depth === 0) return css.slice(start, i + 1);
  }
  return '';
}

describe('reduced motion', () => {
  it('zeroes the duration tokens and the transitions Mantine fixes on its segmented control and action icons', () => {
    const block = reducedMotionBlock();
    for (const token of ['--as-duration-fast', '--as-duration-base', '--as-duration-slow']) {
      expect(block).toContain(`${token}: 0ms`);
    }
    for (const selector of [
      '.mantine-SegmentedControl-indicator',
      '.mantine-SegmentedControl-label',
      '.mantine-ActionIcon-root',
    ]) {
      expect(block).toContain(selector);
    }
    expect(block).toContain('transition-duration: 0ms !important');
  });

  it('turns the press feedback off', () => {
    const block = reducedMotionBlock();
    expect(block).toContain('.mantine-active:active');
    expect(block).toContain('transform: none');
  });
});

describe('motion tokens', () => {
  it('has the two named easings, and the console ease is the ease-out', () => {
    expect(css).toContain('--as-ease-out: cubic-bezier(');
    expect(css).toContain('--as-ease-in-out: cubic-bezier(');
    expect(css).toContain('--as-ease: var(--as-ease-out);');
  });

  it('presses a control to 0.97 on the ease-out, and a disabled one does not move', () => {
    expect(css).toContain('transition: transform var(--as-duration-fast) var(--as-ease-out);');
    expect(css).toContain(
      '.mantine-active:active:not(:disabled, [data-disabled], [data-loading]) {\n  transform: scale(0.97);',
    );
  });
});
