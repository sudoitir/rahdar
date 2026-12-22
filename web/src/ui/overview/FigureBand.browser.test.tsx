import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { contentWidth, Frame, frameOf, renderThemed, settle } from '../../test/browser.tsx';
import { FigureBand, type Figure } from './FigureBand.tsx';

const figures = (count: number): Figure[] =>
  Array.from({ length: count }, (_, i) => ({
    key: String(i),
    label: `Figure ${i}`,
    value: '1,125,171',
    state: 'exact',
  }));

/** The band's width beside the room it has. */
async function widths(count: number, room: number) {
  const { container } = renderThemed(
    <Frame width={room}>
      <FigureBand label="Key figures" figures={figures(count)} />
    </Frame>,
    'light',
  );
  const band = screen.getByRole('region', { name: 'Key figures' });
  await settle(() => String(band.getBoundingClientRect().width) + band.style.cssText);
  return [band.getBoundingClientRect().width, frameOf(container).getBoundingClientRect().width] as const;
}

describe('FigureBand', () => {
  // 1440 and 1280 px windows, and the 600 px that 200% zoom leaves.
  it.each([
    [4, contentWidth(1440) + 15],
    [3, contentWidth(1440) + 15],
    [4, contentWidth(1280)],
    [4, 600],
  ])('ends where its row ends with %i figures in %i px', async (count, room) => {
    const [band, all] = await widths(count, room);
    expect(band).toBeCloseTo(all, 0);
  });

  it('keeps one figure from stretching across the page', async () => {
    const [band, all] = await widths(1, contentWidth(1440));
    expect(band).toBeLessThan(all / 2);
  });
});
