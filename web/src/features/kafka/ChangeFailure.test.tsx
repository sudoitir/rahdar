import { describe, expect, it, vi } from 'vitest';
import userEvent from '@testing-library/user-event';
import { screen } from '@testing-library/react';

import { ApiError } from '../../kernel/api/request.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { ChangeFailure, StaleBanner, isStale, refusedBy } from './ChangeFailure.tsx';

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
        onReviewAgain={() => {}}
      />,
    );
    expect(screen.getByText('Kafka Connect did not apply the change')).toBeInTheDocument();
    expect(screen.getByText(/connect:8083 answered 409\./)).toBeInTheDocument();
    expect(screen.getByText(/Nothing was changed/)).toBeInTheDocument();
  });

  it.each(['outcome-unknown', 'connector-in-doubt'])('never says that nothing changed after %s', (slug) => {
    renderWithProviders(
      <ChangeFailure
        error={error(502, { type: `https://x/problems/${slug}`, system: 'kafka-broker', detail: 'No answer.' })}
        sentTo="The Kafka cluster"
        onReviewAgain={() => {}}
      />,
    );
    expect(screen.getByText('The Kafka cluster did not confirm the change')).toBeInTheDocument();
    expect(screen.getByText(/It may have happened/)).toBeInTheDocument();
    expect(screen.queryByText('Nothing was changed.')).not.toBeInTheDocument();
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
        onReviewAgain={() => {}}
      />,
    );
    expect(screen.getByText(/The cluster has no authorizer\./)).toBeInTheDocument();
    expect(screen.getByText('SecurityDisabledException')).toBeInTheDocument();
    expect(screen.queryByText(/org\.apache/)).not.toBeInTheDocument();
  });

  it('leads a stale review with its headline and a Review again that works', async () => {
    const again = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<StaleBanner what="quotas" onReviewAgain={again} />);
    expect(screen.getByText('The quotas changed after you reviewed this')).toBeInTheDocument();
    expect(screen.getByText('Nothing was applied.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Review again' }));
    expect(again).toHaveBeenCalledOnce();
  });

  it('takes the cluster own stale answer as a stale review, like a failed precondition', () => {
    expect(isStale(error(412, { type: 'about:blank' }))).toBe(true);
    expect(isStale(error(409, { type: 'https://x/problems/kafka-stale' }))).toBe(true);
    expect(isStale(error(409, { type: 'https://x/problems/invalid-quota' }))).toBe(false);
    expect(isStale(null)).toBe(false);
  });
});
