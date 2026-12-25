import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { onlineManager, QueryClient } from '@tanstack/react-query';
import { screen } from '@testing-library/react';

import { renderApp } from '../../test/appShell.tsx';
import { axeViolations, SCHEMES, settle } from '../../test/browser.tsx';
import { operationKeys, type OperationState } from './api.ts';
import { operation, OPERATION_ID, operationDetail } from './fixtures.ts';

/**
 * The operations as Chromium lays them out inside the shell, in both schemes: accessible, and never wider than the
 * page. Every state is seeded into the query cache; there is no network.
 */

beforeAll(() => onlineManager.setOnline(false));
afterAll(() => onlineManager.setOnline(true));

const LONG = 'customer-order-fulfilment-backlog-on-the-eu-west-primary-consumer-group-v2';

function client() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  qc.setQueryData(['auth', 'me'], {
    id: 'u1',
    username: 'operator',
    mustChangePassword: false,
    grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
  });
  return qc;
}

const STATES: OperationState[] = ['SUCCEEDED', 'RUNNING', 'PARTIAL', 'FAILED', 'REFUSED', 'OUTCOME_UNKNOWN', 'HELD'];

async function fits() {
  await settle(() => `${document.body.scrollHeight}`);
  const main = screen.getByRole('main');
  expect(main.scrollWidth).toBeLessThanOrEqual(main.clientWidth);
  expect(await axeViolations(main)).toEqual([]);
}

describe.each(SCHEMES)('operations in %s', (scheme) => {
  it('lists every state', async () => {
    const qc = client();
    qc.setQueryData(operationKeys.list('ALL'), {
      pageParams: [undefined],
      pages: [
        {
          data: STATES.map((state, i) =>
            operation({
              id: `o${i}`,
              state,
              held: state === 'HELD',
              summary:
                i % 2 ? `Purge queue ${LONG} on eu-west` : 'Reset offsets of group analytics to latest on events',
              origin: i % 3 === 0 ? 'CONSOLE' : i % 3 === 1 ? 'AGENT' : 'API',
              tokenName: i % 3 === 0 ? null : 'ci-deploy',
            }),
          ),
          pageSize: 50,
          hasNext: true,
          next: 'o9',
        },
      ],
    });
    renderApp('/operations', qc, scheme);
    await screen.findByRole('table', { name: 'Operations' });
    await fits();
  });

  it('shows one that did part of its work, with a long target and a long cause', async () => {
    const qc = client();
    const cause = `The coordinator of ${LONG} moved while the third topic was being reset.`;
    const [step] = operationDetail().steps;
    qc.setQueryData(
      operationKeys.detail(OPERATION_ID),
      operationDetail(
        {
          display: [
            { label: 'Max delivery attempts', from: '10', to: '3' },
            { label: 'Dead-letter address', from: null, to: LONG },
          ],
          wayBack: { type: 'subscription.seek', input: {}, note: '2 partitions had no offset before.' },
          stepsElsewhere: 2,
          steps: [step, { ...step, id: 42, targetName: LONG, outcome: 'FAILURE', affected: null, error: cause }],
        },
        { state: 'PARTIAL', error: cause },
      ),
    );
    renderApp(`/operations/${OPERATION_ID}`, qc, scheme);
    await screen.findByRole('table', { name: 'Steps' });
    await fits();
  });
});
