import { describe, expect, it } from 'vitest';

import type { Places, Policy } from './api.ts';
import { coverage, namesOther, type Row } from './coverage.ts';
import { OTHER_ID, PAYMENTS, PLACES, policy, PRODUCTION } from './fixtures.ts';

const STAGING = 'e-staging';
const ORDERS = 'c-orders';
const STAGED = 'c-staged';
const places: Places = {
  ...PLACES,
  environments: [...PLACES.environments, { id: STAGING, name: 'staging' }],
  clusters: [
    ...PLACES.clusters,
    { id: ORDERS, name: 'orders', environmentId: PRODUCTION },
    { id: STAGED, name: 'staged', environmentId: STAGING },
  ],
  clusterName: (id) => ({ [PAYMENTS]: 'payments', [ORDERS]: 'orders' })[id] ?? 'staged',
};

const anywhere = { environmentIds: [], clusterIds: [] };
const large = policy({
  ...anywhere,
  id: OTHER_ID,
  name: 'Large purges and moves',
  types: ['message.delete', 'message.move', 'subscription.purge', 'transfer.execute'],
  traits: [],
  minCount: 1000,
});

/** A row in words: each place with what holds there. */
const row = (kind: Row, ...policies: Policy[]) =>
  coverage(policies, places, [kind]).map(({ name, cells: { [kind]: cell } }) =>
    [
      `${name}: ${cell.held}`,
      ...cell.by.map(({ policy: { name: by }, limit }) => (limit ? `${by} (${limit})` : by)),
    ].join(', '),
  );

describe('what waits for a second person', () => {
  it('is partly held where only large changes are, next to a policy for production alone', () => {
    expect(row('DESTRUCTIVE', policy(), large)).toEqual([
      'production: all, Destructive changes in production, Large purges and moves (4 actions, from 1,000 messages)',
      'staging: part, Large purges and moves (4 actions, from 1,000 messages)',
      'Whole installation: none',
    ]);
  });

  it('reads places the policies treat alike as one', () => {
    expect(row('ACCESS_CONTROL', policy({ ...anywhere, name: 'Access', traits: ['ACCESS_CONTROL'] }))).toEqual([
      'production, staging: all, Access',
      'Whole installation: all, Access',
    ]);
  });

  it('is held in full once policies on single clusters add up to every one there', () => {
    const on = (id: string, cluster: string) =>
      policy({ id, name: cluster, environmentIds: [], clusterIds: [cluster === 'orders' ? ORDERS : PAYMENTS] });
    expect(row('DESTRUCTIVE', on('a', 'orders'))[0]).toBe('production: part, orders (on orders)');
    expect(row('DESTRUCTIVE', on('a', 'orders'), on('b', 'payments'))[0]).toMatch(/^production: all/);
  });

  it('places an action by its kind and by what it acts on', () => {
    const named = policy({
      ...anywhere,
      name: 'Named',
      types: ['user.*', 'subscription.seek', 'bulk.execute'],
      traits: [],
    });
    expect(row('DESTRUCTIVE', named)).toEqual([
      'production, staging: part, Named (2 actions)',
      'Whole installation: none',
    ]);
    expect(row('BULK', named)[0]).toBe('production, staging: part, Named (1 action)');
    expect(row('ACCESS_CONTROL', named)).toEqual([
      'production, staging: none',
      'Whole installation: part, Named (7 actions)',
    ]);
  });

  it('keeps an action of no known kind in a row of its own', () => {
    const named = policy({ ...anywhere, name: 'Named', types: ['message.send', 'acme-notes:remove'], traits: [] });
    expect(namesOther([policy(), large])).toBe(false);
    expect(namesOther([named])).toBe(true);
    expect(row('OTHER', named)).toEqual([
      'production, staging: part, Named (2 actions)',
      'Whole installation: part, Named (1 action)',
    ]);
    expect(row('DESTRUCTIVE', named)[0]).toBe('production, staging: none');
  });

  it('takes every action as every kind', () => {
    const every = policy({ ...anywhere, name: 'All', types: ['*'], traits: [] });
    expect(row('SETTINGS', every)).toEqual(['production, staging: all, All', 'Whole installation: all, All']);
  });
});
