import type { SearchClusterRef, SearchPlan } from './api.ts';

export const PROD_EU: SearchClusterRef = { id: 'c-eu', name: 'prod-eu', system: 'kafka', environment: 'production' };
export const PROD_US: SearchClusterRef = { id: 'c-us', name: 'prod-us', system: 'artemis', environment: 'production' };
export const STG: SearchClusterRef = { id: 'c-stg', name: 'stg-1', system: 'rabbitmq', environment: 'staging' };
export const LEGACY: SearchClusterRef = { id: 'c-leg', name: 'qa-legacy', system: 'activemq', environment: 'staging' };

/** A plan as the server would answer `SELECT * FROM orders`, for the tests of the Message search parts. */
export function planOf(overrides: Partial<SearchPlan> = {}): SearchPlan {
  return {
    queryHash: 'h',
    statement: 'MESSAGES',
    verdict: 'OK',
    marks: [],
    scope: { kind: 'ALL', clause: null, searched: [PROD_EU, PROD_US], notReadable: [], leftOut: 0, hiddenNamed: 0 },
    time: { kind: 'NONE', clause: null, from: null, to: null, relative: null },
    clusters: [],
    estimate: { messages: 41000, unavailableReason: null, clusters: 2, targets: 5 },
    budget: {
      maxTargets: 50,
      scanCap: 250000,
      maxRows: 1000,
      costCeiling: 250000,
      timeoutMs: 60000,
      clustersAtOnce: 4,
    },
    fixes: [],
    tail: { allowed: true, reason: null, fix: null },
    clauses: {
      select: { from: 0, to: 7 },
      from: { from: 7, to: 20 },
      where: null,
      groupBy: null,
      orderBy: null,
      limit: null,
    },
    ...overrides,
  };
}
