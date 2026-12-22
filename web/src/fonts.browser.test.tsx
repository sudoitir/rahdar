import { describe, expect, it } from 'vitest';
import { Textarea, TextInput } from '@mantine/core';
import { screen } from '@testing-library/react';

import { Frame, renderThemed } from './test/browser.tsx';
import { CodeEditor } from './ui/CodeEditor.tsx';

/**
 * Overpass draws "ffi", "fi" and "fl" as one shape. In a key, a body or a name every character is drawn, and in the
 * monospace each takes its own column, wherever the face is used: in text, in a field, in the editor and in a plugin.
 */
const MONO = { fontFamily: 'var(--mantine-font-family-monospace)' };

function widthOf(text: string, parent: Element): number {
  const probe = document.createElement('span');
  probe.style.cssText = 'position:absolute;white-space:pre';
  probe.textContent = text;
  parent.append(probe);
  const { width } = probe.getBoundingClientRect();
  probe.remove();
  return width;
}

describe('the typefaces', () => {
  it.each([
    ['code', <code key="c" data-testid="host" />],
    ['a button', <button key="b" type="button" data-testid="host" style={MONO} />],
    ['a plain element of a plugin', <div key="d" data-testid="host" style={MONO} />],
  ])('gives "ffi" three columns of the monospace in %s', (_, host) => {
    renderThemed(host, 'light');
    const at = screen.getByTestId('host');
    expect(getComputedStyle(at).fontFamily).toContain('Rahdar Mono');
    const column = widthOf('0', at);
    expect(column).toBeGreaterThan(5);
    for (const text of ['ffi', 'ff', 'fi', 'fl', 'insufficient_funds']) {
      expect(widthOf(text, at), text).toBeCloseTo(text.length * column, 1);
    }
  });

  it.each([
    ['an input', <TextInput key="i" label="Field" styles={{ input: MONO }} />],
    ['a textarea', <Textarea key="t" label="Field" wrap="off" styles={{ input: MONO }} />],
  ])('gives "ffi" three columns in %s, whose text cannot be measured but its scroll width can', (_, field) => {
    renderThemed(<Frame width={320}>{field}</Frame>, 'light');
    const input = screen.getByLabelText<HTMLInputElement | HTMLTextAreaElement>('Field');
    const scrollOf = (text: string) => {
      input.value = text;
      return input.scrollWidth;
    };
    const plain = scrollOf('abc'.repeat(100));
    expect(plain).toBeGreaterThan(input.clientWidth);
    expect(scrollOf('ffi'.repeat(100))).toBe(plain);
  });

  it('gives "ffi" three columns in the editor', () => {
    const { container } = renderThemed(<CodeEditor label="Body" language="json" value={'"ffi"\n"abc"'} />, 'light');
    const [first, second] = [...container.querySelectorAll('.cm-line')].map((line) => {
      const range = document.createRange();
      range.selectNodeContents(line);
      return range.getBoundingClientRect().width;
    });
    expect(first).toBeGreaterThan(20);
    expect(first).toBeCloseTo(second, 1);
  });

  it.each(['--mantine-font-family', '--as-font-name', '--mantine-font-family-monospace'])(
    'gives every character of %s a width, so that none is drawn over the letter beside it',
    (family) => {
      renderThemed(<div data-testid="host" style={{ fontFamily: `var(${family})` }} />, 'light');
      const at = screen.getByTestId('host');
      const printable = Array.from({ length: 0xff - 0x20 }, (_, i) => String.fromCodePoint(0x21 + i)).filter(
        (c) => !/\p{C}/u.test(c),
      );
      expect([...printable, '\u02c6', '\u02da', '\u02dc'].filter((c) => widthOf(c, at) < 1.5)).toEqual([]);
    },
  );

  it('draws every character of a name', () => {
    renderThemed(<div data-testid="host" style={{ fontFamily: 'var(--as-font-name)' }} />, 'light');
    const at = screen.getByTestId('host');
    // A joiner that forbids the ligature and has no width of its own: the same letters, drawn one by one.
    for (const text of ['ffi', 'fi', 'fl', 'ff']) {
      expect(widthOf(text, at), text).toBeCloseTo(widthOf([...text].join('\u200c'), at), 1);
    }
  });
});
