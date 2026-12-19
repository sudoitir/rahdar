import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';

const received = vi.hoisted(() => ({ props: undefined as Record<string, unknown> | undefined }));
vi.mock('@mantine/charts', () => ({
  Sparkline: (props: Record<string, unknown>) => {
    received.props = props;
    return <div role={props.role as string} aria-label={props['aria-label'] as string} />;
  },
}));

const { Sparkline } = await import('./Sparkline.tsx');

describe('Sparkline', () => {
  beforeEach(() => {
    received.props = undefined;
  });

  it('describes the whole reading as an image', () => {
    renderWithProviders(
      <Sparkline values={[1, 2, 3]} description="Messages added over the last hour: latest 3, rising" />,
    );
    expect(
      screen.getByRole('img', { name: 'Messages added over the last hour: latest 3, rising' }),
    ).toBeInTheDocument();
  });

  it('keeps a missing sample a gap, never a zero', () => {
    renderWithProviders(<Sparkline values={[1, null, 3]} description="d" />);
    expect(received.props?.data).toEqual([1, null, 3]);
    expect(received.props?.connectNulls).toBe(false);
  });

  it('draws in the neutral stroke, with no fill and no animation', () => {
    renderWithProviders(<Sparkline values={[1, 2]} description="d" />);
    expect(received.props).toMatchObject({
      color: 'var(--as-chart-1)',
      withGradient: false,
      fillOpacity: 0,
      areaProps: { isAnimationActive: false },
    });
  });

  it('draws nothing from fewer than two known samples', () => {
    renderWithProviders(<Sparkline values={[null, 3, null]} description="d" />);
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(received.props).toBeUndefined();
  });
});
