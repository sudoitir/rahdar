import { describe, expect, it } from 'vitest';

import { renderWithProviders } from '../../test/render.tsx';
import { StateGlyph } from './StateGlyph.tsx';
import { STATE_ORDER } from './state.ts';

describe('StateGlyph', () => {
  it('is decoration: hidden from assistive technology, the words are beside it', () => {
    const { container } = renderWithProviders(<StateGlyph kind="live" />);
    const svg = container.querySelector('svg');
    expect(svg).toHaveAttribute('aria-hidden', 'true');
    expect(svg).not.toHaveAttribute('role');
  });

  it('draws a different shape for every state, so none is told apart by colour alone', () => {
    const shapes = STATE_ORDER.map((kind) => {
      const { container, unmount } = renderWithProviders(<StateGlyph kind={kind} />);
      const markup = container.querySelector('svg')!.innerHTML;
      unmount();
      return markup;
    });
    expect(new Set(shapes).size).toBe(STATE_ORDER.length);
  });
});
