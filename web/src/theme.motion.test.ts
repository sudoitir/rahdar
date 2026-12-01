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
});
