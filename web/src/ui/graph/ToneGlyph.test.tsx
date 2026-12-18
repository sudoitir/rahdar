import { describe, expect, it } from 'vitest';

import { renderWithProviders } from '../../test/render.tsx';
import { ToneGlyph } from './ToneGlyph.tsx';

describe('ToneGlyph', () => {
  it('draws a different shape for each tone and is hidden from assistive technology', () => {
    const shapes = (['ok', 'warn', 'danger', 'unknown'] as const).map((tone) => {
      const { container, unmount } = renderWithProviders(<ToneGlyph tone={tone} />);
      const svg = container.querySelector('svg')!;
      expect(svg).toHaveAttribute('aria-hidden', 'true');
      const markup = svg.innerHTML;
      unmount();
      return markup;
    });
    expect(new Set(shapes).size).toBe(4);
  });
});
