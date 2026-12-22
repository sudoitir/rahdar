import { describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';

import { renderThemed, settle } from '../../test/browser.tsx';
import { measure, node } from '../../test/topologyGraphs.ts';
import { Tile } from './Tile.tsx';

const NAME = 'artemis-secondary-backup-of-the-west';

const down = node({
  id: 'a1',
  name: NAME,
  role: 'Backup',
  mark: 'live',
  state: 'Serving',
  measures: [measure({ key: 'disk', label: 'Disk used', value: 0.42, unit: 'ratio' })],
});

/** What a tile says stays clear of its edge at every size, and a long name keeps the end that tells it from its pair. */
describe.each([
  ['full', 12],
  ['compact', 12],
  ['cell', 7],
] as const)('a %s tile', (tier, space) => {
  it(`keeps its words at least ${space} px from its edge`, async () => {
    const { container } = renderThemed(
      <div style={{ inlineSize: 204 }}>
        <Tile
          node={down}
          tier={tier}
          figure={down.measures[0]!}
          selected={false}
          tabStop
          onSelect={vi.fn()}
          renderMarks={() => <span>Alert</span>}
        />
      </div>,
      'light',
    );
    await settle(() => String(container.querySelectorAll('[data-ellipsis]').length));
    const tile = screen.getByRole('button').getBoundingClientRect();
    const shown = [...container.querySelectorAll<HTMLElement>('button > span')]
      .map((line) => line.getBoundingClientRect())
      .filter((line) => line.width > 1);
    expect(Math.min(...shown.map((line) => line.top)) - tile.top).toBeGreaterThanOrEqual(space);
    expect(tile.bottom - Math.max(...shown.map((line) => line.bottom))).toBeGreaterThanOrEqual(space);
    expect(Math.min(...shown.map((line) => line.left)) - tile.left).toBeGreaterThanOrEqual(space);
    expect(container.querySelector('[data-ellipsis]')).toHaveTextContent(NAME.slice(-12));
    expect(screen.getByText('Alert').getBoundingClientRect().right).toBeLessThanOrEqual(tile.right - space);
  });
});
