import type { Operation, OperationDetail } from './api.ts';

export const OPERATION_ID = '019b4a10-6f4e-7d4a-9a8e-1c2d3e4f5a6b';

/** An operation as the list shows it: an offset reset that is done. */
export function operation(over: Partial<Operation> = {}): Operation {
  return {
    id: OPERATION_ID,
    type: 'subscription.seek',
    summary: 'Reset offsets of group analytics to latest on events',
    state: 'SUCCEEDED',
    origin: 'CONSOLE',
    username: 'alice',
    tokenName: null,
    clusterId: null,
    askedAt: '2026-12-21T10:00:00Z',
    endedAt: '2026-12-21T10:00:01.400Z',
    affected: 3,
    error: null,
    held: false,
    ...over,
  };
}

/** The same as its page shows it. */
export function operationDetail(
  over: Partial<OperationDetail> = {},
  summary: Partial<Operation> = {},
): OperationDetail {
  return {
    operation: operation(summary),
    typeVersion: 1,
    display: [
      { label: 'Cluster', from: null, to: 'events' },
      { label: 'Group', from: null, to: 'analytics' },
      { label: 'Reset to', from: null, to: 'latest' },
    ],
    policy: null,
    approver: null,
    bypassed: false,
    wayBack: null,
    steps: [
      {
        id: 41,
        at: '2026-12-21T10:00:00.200Z',
        action: 'RESET_GROUP_OFFSETS',
        targetType: 'SUBSCRIPTION',
        targetName: 'analytics',
        clusterId: null,
        outcome: 'SUCCESS',
        affected: 3,
        error: null,
      },
    ],
    stepsElsewhere: 0,
    mine: true,
    ...over,
  };
}
