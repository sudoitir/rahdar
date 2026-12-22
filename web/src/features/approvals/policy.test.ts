import { describe, expect, it } from 'vitest';

import { actionGroups, actionLabel, coveredActions } from './actions.ts';
import { PAYMENTS, PLACES, policy, PRODUCTION, TYPES } from './fixtures.ts';
import {
  differences,
  draftOf,
  EMPTY,
  gaps,
  problems,
  sameDraft,
  sizeText,
  suggestedName,
  templates,
  whatText,
  whereText,
} from './policy.ts';
import { comparedSearch, startSearch } from './search.ts';

describe('actions', () => {
  it('names a known one, a plugin’s and all that start alike in words', () => {
    expect(actionLabel('subscription.purge')).toBe('Purge a queue or subscription');
    expect(actionLabel('acme-notes:remove-all')).toBe('Remove all');
    expect(actionLabel('message.*')).toBe('Every message action');
    expect(actionLabel('kafka.*')).toBe('Every Kafka action');
    expect(actionLabel('acme-notes:*')).toBe('Every action of plugin acme-notes');
  });

  it('never offers one that is never held, and keeps one the policy names although it is gone', () => {
    const groups = actionGroups(TYPES, ['gone-plugin:run', 'message.move']);
    const values = groups.flatMap((group) => group.items.map((item) => item.value));
    expect(values).not.toContain('cluster.check-features');
    expect(values.filter((value) => value === 'message.move')).toHaveLength(1);
    expect(groups.find((group) => group.group === 'Named by this policy')?.items).toEqual([
      { value: 'gone-plugin:run', label: 'Run' },
    ]);
    expect(groups.find((group) => group.group === 'Whole groups')?.items.map((item) => item.value)).toEqual([
      'acme-notes:*',
      'message.*',
      'subscription.*',
    ]);
  });

  it('covers by a prefix what starts so, and nothing else', () => {
    expect(coveredActions(['message.*'], TYPES)).toEqual(['Delete messages', 'Move messages']);
    expect(coveredActions(['cluster.*'], TYPES)).toEqual([]);
  });
});

describe('a policy in words', () => {
  it('says what, where and how large', () => {
    expect(whatText(policy())).toBe('Destroys or moves data');
    expect(whatText({ types: ['subscription.purge'], traits: ['DESTRUCTIVE'] })).toBe(
      'Purge a queue or subscription, if it destroys or moves data',
    );
    expect(whereText(policy(), PLACES)).toBe('production');
    expect(whereText({ environmentIds: [PRODUCTION], clusterIds: [PAYMENTS] }, PLACES)).toBe(
      'payments, while in production',
    );
    expect(whereText({ environmentIds: [], clusterIds: [] }, PLACES)).toBe('Everywhere');
    expect(sizeText({ minCount: 1000 })).toBe('From 1,000 messages');
    expect(sizeText({ minCount: 0 })).toBe('Any size');
  });

  it('suggests a name nobody uses yet', () => {
    const draft = { ...EMPTY, traits: ['DESTRUCTIVE' as const], environmentIds: [PRODUCTION] };
    expect(suggestedName(draft, PLACES, [])).toBe('Destructive changes in production');
    expect(suggestedName(draft, PLACES, ['destructive changes in production'])).toBe(
      'Destructive changes in production 2',
    );
    expect(suggestedName(EMPTY, PLACES, [])).toBe('');
  });

  it('says what a policy on some clusters cannot cover', () => {
    expect(gaps(EMPTY, PLACES)).toEqual([]);
    expect(gaps(draftOf(policy()), PLACES)).toHaveLength(1);
    const elsewhere = { ...PLACES, clusters: [{ id: PAYMENTS, name: 'payments', environmentId: 'staging' }] };
    expect(gaps(draftOf(policy({ clusterIds: [PAYMENTS] })), elsewhere)[1]).toMatch(/covers nothing now/);
  });
});

describe('two versions of a policy', () => {
  it('differ by the fields that changed, with places by name', () => {
    const before = draftOf(policy());
    const after = draftOf(policy({ clusterIds: [PAYMENTS], environmentIds: [], ttlSeconds: 7200, mfaRequired: true }));
    expect(differences(before, after, PLACES)).toEqual([
      { field: 'Environments', before: 'production', after: 'Any' },
      { field: 'Clusters', before: 'Any', after: 'payments' },
      { field: 'Waits at most', before: '1 day', after: '2 hours' },
      { field: 'Second factor', before: 'Not required', after: 'Required' },
    ]);
  });

  it('are the same in another order', () => {
    const one = draftOf(policy({ traits: ['BULK', 'DESTRUCTIVE'] }));
    expect(sameDraft(one, { ...one, traits: ['DESTRUCTIVE', 'BULK'] })).toBe(true);
    expect(sameDraft(one, { ...one, minCount: 1 })).toBe(false);
  });
});

describe('what the form checks', () => {
  it('refuses what the server would', () => {
    const draft = { ...EMPTY, name: 'Taken', minCount: Number.NaN, tolerancePct: 1001, ttlSeconds: 31 * 86_400 };
    expect(Object.keys(problems(draft, ['taken'])).sort()).toEqual(['minCount', 'name', 'tolerancePct', 'ttlSeconds']);
    expect(problems({ ...EMPTY, name: 'New' }, ['taken'])).toEqual({});
  });
});

describe('the ready-made policies', () => {
  it('name the production environment, and only actions there are', () => {
    const [destructive, , large] = templates(PLACES, TYPES);
    expect(destructive.draft.environmentIds).toEqual([PRODUCTION]);
    expect(large.draft.types).toEqual(['message.delete', 'message.move', 'subscription.purge']);
  });

  it.each(['pre-production', 'non-prod', 'staging', 'products'])('do not take %s for production', (name) => {
    const [destructive] = templates({ environments: [{ id: 'e', name }] }, TYPES);
    expect(destructive.draft.environmentIds).toEqual([]);
    expect(destructive.title).toBe('Everything destructive');
  });
});

describe('the addresses', () => {
  it('keep what they know and drop the rest', () => {
    expect(startSearch({ from: 'access', x: 1 })).toEqual({ from: 'access' });
    expect(comparedSearch({ before: 2, after: '3' })).toEqual({ before: 2, after: 3 });
    expect(comparedSearch({ before: -1, after: 'x' })).toEqual({});
  });
});
