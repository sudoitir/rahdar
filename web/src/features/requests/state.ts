import type { RequestView } from './api.ts';

const STATES = {
  OPEN: { words: 'Waiting', tone: 'info' },
  DONE: { words: 'Created', tone: 'neutral' },
  DECLINED: { words: 'Declined', tone: 'warning' },
  WITHDRAWN: { words: 'Withdrawn', tone: 'neutral' },
} as const;

/** Where a request stands, in words. */
export const stateOf = (r: RequestView) => STATES[r.state];
