import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import type { CapabilitiesView } from './api.ts';
import { CapabilityLedger } from './CapabilityLedger.tsx';

const AVAILABLE = { status: 'AVAILABLE', reason: 'ok' } as const;

function capabilities(findings: CapabilitiesView['findings']): CapabilitiesView {
  return {
    managementRead: AVAILABLE,
    managementWrite: AVAILABLE,
    notifications: AVAILABLE,
    messageIo: AVAILABLE,
    slowConsumerDetection: AVAILABLE,
    versionGates: [],
    findings,
  } as CapabilitiesView;
}

describe('CapabilityLedger on a system that assesses its own capabilities', () => {
  it('words a row the system does not have as Not applicable, with its reason, and not as unavailable', async () => {
    renderWithProviders(
      <CapabilityLedger
        capabilities={capabilities([
          { capability: 'Describe the cluster', status: 'AVAILABLE', reason: 'ok', applicable: true },
          {
            capability: 'Routing (diverts and bridges)',
            status: 'UNAVAILABLE',
            reason: 'A Kafka topic is a log: it has no diverts or bridges to route with.',
            applicable: false,
          },
        ])}
      />,
    );

    const row = screen.getByRole('button', { name: /Routing \(diverts and bridges\)/ });
    expect(row).toHaveTextContent('Not applicable');
    expect(row).not.toHaveTextContent('Unavailable');
    await userEvent.click(row);
    expect(row).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByText(/has no diverts or bridges to route with/)).toBeInTheDocument();
  });

  it('still words an applicable row that is not available as Unavailable', () => {
    renderWithProviders(
      <CapabilityLedger
        capabilities={capabilities([
          { capability: 'Move records', status: 'UNAVAILABLE', reason: 'A log is append-only.', applicable: true },
        ])}
      />,
    );

    expect(screen.getByRole('button', { name: /Move records/ })).toHaveTextContent('Unavailable');
  });
});
