import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

import { ApiError } from '../../kernel/api/request.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { ChangeFailure, refusedBy } from './ChangeFailure.tsx';

const error = (status: number, body: Record<string, unknown>) => new ApiError(status, body);

describe('who refused a change', () => {
  it('names Kafka Connect for a Connect problem and the cluster for a broker one', () => {
    expect(
      refusedBy(error(409, { type: 'https://x/problems/connect-rebalancing', detail: 'd' }), 'The Kafka cluster'),
    ).toBe('Kafka Connect');
    expect(refusedBy(error(409, { type: 'https://x/problems/invalid-quota' }), 'Kafka Connect')).toBe(
      'The Kafka cluster',
    );
    expect(refusedBy(error(502, { type: 'about:blank', brokerErrorKind: 'authorization' }), 'Kafka Connect')).toBe(
      'The Kafka cluster',
    );
  });

  it('takes the system the server names over a guess from the type', () => {
    expect(refusedBy(error(409, { type: 'about:blank', system: 'kafka-connect' }), 'The Kafka cluster')).toBe(
      'Kafka Connect',
    );
    expect(refusedBy(error(409, { type: 'about:blank', system: 'kafka-broker' }), 'Kafka Connect')).toBe(
      'The Kafka cluster',
    );
  });

  it('names Rahdar for its own refusals and the system asked when the type says nothing', () => {
    expect(refusedBy(error(403, { type: 'about:blank' }), 'Kafka Connect')).toBe('Rahdar');
    expect(refusedBy(error(500, { type: 'about:blank' }), 'Kafka Connect')).toBe('Kafka Connect');
  });

  it('shows the cause in the system own words and that nothing ran', () => {
    renderWithProviders(
      <ChangeFailure
        error={error(409, { type: 'https://x/problems/connect-rebalancing', detail: 'connect:8083 answered 409.' })}
        sentTo="The Kafka cluster"
      />,
    );
    expect(screen.getByText('Kafka Connect did not apply the change')).toBeInTheDocument();
    expect(screen.getByText(/connect:8083 answered 409\./)).toBeInTheDocument();
    expect(screen.getByText(/Nothing was changed/)).toBeInTheDocument();
  });

  it('says a Java exception in words, with its short class name second and no package', () => {
    renderWithProviders(
      <ChangeFailure
        error={error(502, {
          type: 'about:blank',
          system: 'kafka-broker',
          detail:
            'org.apache.kafka.common.errors.SecurityDisabledException: No Authorizer is configured on the broker.',
        })}
        sentTo="The Kafka cluster"
      />,
    );
    expect(screen.getByText(/The cluster has no authorizer\./)).toBeInTheDocument();
    expect(screen.getByText('SecurityDisabledException')).toBeInTheDocument();
    expect(screen.queryByText(/org\.apache/)).not.toBeInTheDocument();
  });
});
