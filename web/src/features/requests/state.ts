import type { RequestView } from './api.ts';

const STATES = {
  OPEN: { words: 'Waiting', tone: 'info' },
  DONE: { words: 'Created', tone: 'neutral' },
  DECLINED: { words: 'Declined', tone: 'warning' },
  WITHDRAWN: { words: 'Withdrawn', tone: 'neutral' },
} as const;

/** Where a request stands, in words. */
export const stateOf = (r: RequestView) =>
  r.access && r.state === 'DONE' ? { words: 'Access given', tone: 'neutral' as const } : STATES[r.state];

/** What is asked for, for a list of both. */
export const wantsOf = (r: RequestView) => (r.access ? 'Access' : 'New');
