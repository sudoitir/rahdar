import { describe, expect, it } from 'vitest';

import type { Row } from './actions.ts';
import type { Places, Policy, Trait } from './api.ts';
import { coverage, namesHidden, namesOther } from './coverage.ts';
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

  it('is never held in full by policies that name clusters, also when they name every one there', () => {
    const on = (name: string, ...clusterIds: string[]) => policy({ id: name, name, environmentIds: [], clusterIds });
    expect(row('DESTRUCTIVE', on('One', ORDERS))[0]).toBe('production: part, One (on orders)');
    // A new cluster there, or one the reader may not see, is not among them.
    expect(row('DESTRUCTIVE', on('One', ORDERS), on('Two', PAYMENTS))[0]).toBe(
      'production: part, One (on orders), Two (on payments)',
    );
    expect(row('ACCESS_CONTROL', policy({ ...on('Both', ORDERS, PAYMENTS), traits: ['ACCESS_CONTROL'] }))[0]).toBe(
      'production: part, Both (on orders, payments)',
    );
  });

  it('does not count registering a cluster for a policy that names clusters', () => {
    const named = policy({ environmentIds: [], clusterIds: [ORDERS], types: ['cluster.*'], traits: [], name: 'Named' });
    expect(row('ACCESS_CONTROL', named)[0]).toBe('production: part, Named (4 actions, on orders)');
    expect(row('ACCESS_CONTROL', { ...named, clusterIds: [] })[0]).toBe('production, staging: part, Named (5 actions)');
  });

  it('says when a policy names a place that the reader does not see', () => {
    expect(namesHidden([policy(), large], places)).toBe(false);
    expect(namesHidden([policy({ clusterIds: ['c-hidden'] })], places)).toBe(true);
    expect(namesHidden([policy({ environmentIds: ['e-hidden'] })], places)).toBe(true);
  });

  it('puts an action that is named with a kind in the row of that kind', () => {
    const both = (types: string[], ...traits: Trait[]) => policy({ ...anywhere, name: 'Both', types, traits });
    const update = both(['subscription.update'], 'DESTRUCTIVE');
    expect(row('DESTRUCTIVE', update)[0]).toBe('production, staging: part, Both (1 action)');
    expect(namesOther([update])).toBe(false);
    expect(namesOther([{ ...update, traits: [] }])).toBe(true);
    expect(row('BULK', both(['acme-notes:remove'], 'BULK'))[0]).toBe('production, staging: part, Both (1 action)');
    expect(namesOther([both(['acme-notes:remove'], 'BULK')])).toBe(false);
  });

  it('takes installing a plugin for an access change, and a broker setting for both of its kinds', () => {
    const named = policy({ ...anywhere, name: 'Named', types: ['plugin.enable', 'broker.update-config'], traits: [] });
    expect(row('DESTRUCTIVE', named)).toEqual([
      'production, staging: part, Named (1 action)',
      'Whole installation: none',
    ]);
    expect(row('SETTINGS', named)[0]).toBe('production, staging: part, Named (1 action)');
    expect(row('ACCESS_CONTROL', named)[1]).toBe('Whole installation: part, Named (1 action)');
  });

  it('shows nothing as held for actions that never are', () => {
    const named = policy({ ...anywhere, types: ['user.session.*'], traits: [] });
    expect(namesOther([named])).toBe(false);
    expect(row('ACCESS_CONTROL', named)[1]).toBe('Whole installation: none');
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
