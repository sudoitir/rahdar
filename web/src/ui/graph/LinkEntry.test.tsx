import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { LinkEntry } from './LinkEntry.tsx';
import { linkWords } from './linkWords.ts';

describe('linkWords', () => {
  it('joins two nodes with a direction when it has one, and says its count and whether it is broken', () => {
    expect(linkWords({ from: 'a', to: 'b', directed: true, words: 'shovel failing', count: 1200, broken: true })).toBe(
      'a to b: shovel failing (1,200), broken',
    );
    expect(linkWords({ from: 'a', to: 'b', directed: false, words: 'in step', broken: false })).toBe(
      'a and b: in step',
    );
  });

  it('leaves the ends out where the place already names them', () => {
    expect(linkWords({ directed: true, words: 'Replicating, in sync', broken: false })).toBe('Replicating, in sync');
  });
});

describe('LinkEntry', () => {
  it('reads the same words in every place, with its tone as a shape beside them', () => {
    const { container } = renderWithProviders(
      <LinkEntry
        tone="danger"
        directed
        from="kafka-c03"
        to="kafka-c07"
        words="2 partitions cannot replicate"
        count={2}
        broken
      />,
    );
    expect(screen.getByText('kafka-c03 to kafka-c07: 2 partitions cannot replicate (2), broken')).toBeInTheDocument();
    expect(container.querySelector('svg')).toHaveAttribute('aria-hidden', 'true');
  });
});
