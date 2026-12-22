import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { Lane, type LaneReading } from './Lane.tsx';

const quiet = (waiting: number): LaneReading => ({
  waiting,
  arriving: null,
  leaving: null,
  exit: 'open',
  tone: 'quiet',
});
const geometry = { width: 600, height: 24, road: 0, cut: 0 };

/** The lengths of the loads of a lane, the total first. */
function lengths(name: string): number[] {
  const loads = screen.getByRole('img', { name }).querySelectorAll('g > rect[height="24"]');
  // Each load is its body and then its edge.
  return [...loads].filter((_, i) => i % 2 === 0).map((rect) => Number(rect.getAttribute('width')));
}

describe('Lane', () => {
  it('draws a subscription as long inside a total as in a lane of its own', () => {
    renderWithProviders(
      <>
        <Lane reading={quiet(61_218)} label="alone" geometry={geometry} />
        <Lane
          reading={quiet(79_896)}
          part={{ key: 'l', name: 'ledger.postings', waiting: 61_218, tone: 'warning' }}
          label="inside"
          geometry={geometry}
        />
      </>,
    );
    const [alone] = lengths('alone');
    const [total, part] = lengths('inside');
    expect(part).toBeCloseTo(alone);
    expect(total).toBeGreaterThan(part);
  });

  it('names the part and its amount where they fit', () => {
    renderWithProviders(
      <Lane
        reading={quiet(30_204)}
        part={{ key: 'l', name: 'ledger.postings', waiting: 23_915, tone: 'warning' }}
        label="payments-b1"
        geometry={geometry}
      />,
    );
    expect(screen.getByText(/ledger\.postings/)).toHaveTextContent('ledger.postings 23,915');
  });
});
