import { beforeEach, describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { setDisplayZone } from '../../kernel/time/timezone.ts';
import { renderWithProviders } from '../../test/render.tsx';
import type { MetricSeries } from './api.ts';
import { MetricPlot } from './MetricPlot.tsx';

const at = (minute: number) => Date.UTC(2026, 0, 1, 14, minute);

describe('MetricPlot', () => {
  beforeEach(() => setDisplayZone('UTC'));

  it('puts samples far apart at the end of their own buckets', async () => {
    const points = [0, 30].map((m) => ({ ts: new Date(at(m)).toISOString(), value: m + 1 }));
    renderWithProviders(
      <MetricPlot
        label="Depth"
        lines={[{ key: 'd', label: '', series: { metric: 'm', points } as unknown as MetricSeries, weight: 'strong' }]}
        format={String}
        time={{ range: '1h', step: 'PT1M', from: at(0), to: at(60) }}
      />,
    );
    await screen.findByRole('img', { name: 'Depth' });
    await userEvent.tab();
    await userEvent.keyboard('{Home}');
    expect(screen.getByText('14:01')).toBeInTheDocument();
  });
});
