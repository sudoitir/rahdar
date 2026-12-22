import { describe, expect, it } from 'vitest';

import type { ImportResult, PolicyFile } from './api.ts';
import {
  byAttention,
  deletedIn,
  exportName,
  lacking,
  policyFate,
  readPolicyFile,
  routeFate,
  sumOf,
} from './transfer.ts';

const imported = (over: Partial<ImportResult['policies'][number]> = {}) => ({
  id: 'p1',
  name: 'Purges',
  version: 1,
  outcome: 'NEW' as const,
  versionsAdded: 1,
  reason: null,
  ...over,
});
const result = (over: Partial<ImportResult> = {}): ImportResult => ({
  staged: true,
  stored: false,
  policies: [],
  grants: [],
  notificationRoutes: [],
  ...over,
});
const route = (outcome: ImportResult['notificationRoutes'][number]['outcome']) => ({
  channelId: 'c1',
  channel: 'on-call',
  outcome,
  reason: null,
});
const NOBODY = () => false;

describe('a file of policies', () => {
  it('is read when it is one', () => {
    expect(readPolicyFile('{"format":"approval-policies","formatVersion":1,"policies":[]}')).toMatchObject({
      formatVersion: 1,
    });
  });

  it.each([
    ['not json', /not JSON/],
    ['null', /no approval policies/],
    ['{"format":"other","policies":[]}', /no approval policies/],
    ['{"format":"approval-policies"}', /no approval policies/],
  ])('says what is wrong with %s', (text, problem) => {
    expect(readPolicyFile(text)).toMatch(problem);
  });

  it('knows which policies are deleted by their highest version, in any order', () => {
    const file = {
      policies: [
        { id: 'gone', versions: [{ version: 3, deleted: true }, { version: 1 }] },
        { id: 'back', versions: [{ version: 1, deleted: true }, { version: 2 }] },
        { id: 'none', versions: [] },
      ],
    } as unknown as PolicyFile;
    expect([...deletedIn(file)]).toEqual(['gone']);
  });
});

describe('what happens to each', () => {
  it('says so of a policy, and that a deletion is one', () => {
    expect(policyFate(imported(), false)).toEqual({ word: 'Added', more: undefined });
    expect(policyFate(imported(), true).word).toBe('Only its history');
    expect(policyFate(imported({ outcome: 'EXTENDED', versionsAdded: 2, version: 4 }), false).more).toBe(
      '2 versions added. Version 4 decides.',
    );
    expect(policyFate(imported({ outcome: 'EXTENDED' }), true)).toMatchObject({ word: 'Deleted', tone: 'danger' });
    expect(policyFate(imported({ outcome: 'NEWER_HERE', version: 5 }), false).more).toMatch(/Version 5/);
    expect(policyFate(imported({ outcome: 'LEFT_OUT', reason: 'No name.' }), false)).toMatchObject({
      more: 'No name.',
    });
  });

  it('puts what cannot be taken first, then deletions', () => {
    const list = [
      imported({ id: 'same', outcome: 'UNCHANGED' }),
      imported({ id: 'changed', outcome: 'EXTENDED' }),
      imported({ id: 'deleted', outcome: 'EXTENDED' }),
      imported({ id: 'left', outcome: 'LEFT_OUT' }),
    ];
    expect(byAttention(list, new Set(['deleted'])).map(({ id }) => id)).toEqual(['left', 'deleted', 'changed', 'same']);
  });

  it('marks a channel that is no longer told', () => {
    expect(routeFate(route('REMOVED'))).toMatchObject({ word: 'No longer told', tone: 'warning' });
    expect(routeFate(route('NEW')).tone).toBeUndefined();
  });
});

describe('the whole import', () => {
  it('changes nothing when everything is here', () => {
    expect(sumOf(result({ policies: [imported({ outcome: 'UNCHANGED' })] })).changes).toBe(false);
    expect(sumOf(result({ notificationRoutes: [route('REMOVED')] })).changes).toBe(true);
  });

  it('names each permission that is missing for what it changes, and no other', () => {
    const grant = { roleId: 'r', role: 'Ops', heldPermission: 'a:b', permission: 'approval:decide', users: 1 };
    expect(lacking(result({ policies: [imported()] }), NOBODY)).toEqual([]);
    expect(lacking(result({ grants: [grant] }), NOBODY)).toEqual([expect.stringContaining('user:admin')]);
    expect(lacking(result({ notificationRoutes: [route('NEW')] }), NOBODY)).toEqual([
      expect.stringContaining('alert:write'),
    ]);
    expect(lacking(result({ notificationRoutes: [route('LEFT_OUT')] }), NOBODY)).toEqual([]);
  });

  it('names the exported file by its day', () => {
    expect(exportName(new Date('2026-12-22T09:30:00Z'))).toBe('approval-policies-2026-12-22.json');
  });
});
