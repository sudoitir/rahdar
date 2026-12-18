import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { measure } from '../../test/topologyGraphs.ts';
import { LoadBar } from './LoadBar.tsx';

const GIB = 1024 ** 3;

describe('LoadBar', () => {
  it('states the label, the value and its limit in words, with a bar', () => {
    const { container } = renderWithProviders(
      <LoadBar
        variant="tile"
        measure={measure({ key: 'memory', label: 'Memory', value: 2 * GIB, limit: 4 * GIB, unit: 'bytes' })}
      />,
    );
    expect(screen.getByText('Memory')).toBeInTheDocument();
    expect(screen.getByText('2.0 GiB of 4.0 GiB')).toBeInTheDocument();
    expect(container.querySelector('[style*="--fill: 50%"]')).not.toBeNull();
  });

  it('says "Not reported" with its reason, never zero, and draws no bar', () => {
    const { container } = renderWithProviders(
      <LoadBar
        variant="tile"
        measure={measure({
          key: 'memory',
          label: 'Memory',
          limit: 4 * GIB,
          unit: 'bytes',
          reason: 'Standby: not serving',
        })}
      />,
    );
    const value = screen.getByText('Not reported: Standby: not serving');
    expect(value).toHaveAttribute('title', 'Standby: not serving');
    expect(container.querySelector('span')!.textContent).not.toMatch(/\b0\b/);
    expect(container.querySelector('[style*="--fill"]')).toBeNull();
  });

  it('shows a figure past its limit as it is, with the bar full and the words saying so', () => {
    const { container } = renderWithProviders(
      <LoadBar
        variant="tile"
        measure={measure({ key: 'memory', label: 'Memory', value: 6 * GIB, limit: 4 * GIB, unit: 'bytes' })}
      />,
    );
    expect(screen.getByText('6.0 GiB of 4.0 GiB')).toBeInTheDocument();
    expect(screen.getByText('over its limit')).toBeInTheDocument();
    expect(container.querySelector('[style*="--fill: 100%"]')).not.toBeNull();
  });

  it('says "below its minimum" for a floor that is breached', () => {
    renderWithProviders(
      <LoadBar
        variant="panel"
        measure={measure({
          key: 'disk',
          label: 'Disk free',
          value: 1 * GIB,
          limit: 2 * GIB,
          limitKind: 'floor',
          unit: 'bytes',
        })}
      />,
    );
    expect(screen.getByText(/below its minimum/)).toBeInTheDocument();
  });

  it('keeps the words for a cell, whose short "over" has the full words beside it for a reader', () => {
    renderWithProviders(
      <LoadBar
        variant="cell"
        measure={measure({ key: 'fds', label: 'File descriptors', value: 70000, limit: 65536 })}
      />,
    );
    expect(screen.getByText('over')).toBeInTheDocument();
    expect(screen.getByText('(over its limit)')).toBeInTheDocument();
  });
});
