import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { OverviewSkeleton } from './OverviewSkeleton.tsx';

describe('OverviewSkeleton', () => {
  it('holds every region of the page, each named by its heading, and claims no state', () => {
    renderWithProviders(<OverviewSkeleton />);
    for (const name of ['Health', 'Needs attention', 'Key figures', 'Recent activity', 'Nodes']) {
      expect(screen.getByRole('heading', { level: 2, name })).toBeInTheDocument();
    }
    expect(screen.getAllByText("Loading the cluster's overview").length).toBeGreaterThan(0);
    expect(screen.queryByText('Nothing needs attention.')).not.toBeInTheDocument();
    expect(screen.queryByText('Unavailable')).not.toBeInTheDocument();
  });

  it('holds seven figure tiles, one of them wide', () => {
    renderWithProviders(<OverviewSkeleton />);
    const band = screen.getAllByRole('region', { name: 'Key figures' }).find((region) => region.querySelector('dl'))!;
    expect(band.querySelectorAll('dl')).toHaveLength(7);
    expect(band.querySelectorAll('[data-wide]')).toHaveLength(1);
  });
});
