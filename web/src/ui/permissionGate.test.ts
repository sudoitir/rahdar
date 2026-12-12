import { describe, expect, it } from 'vitest';

import { permissionGate } from './permissionGate.ts';

describe('permissionGate', () => {
  it('names the cluster as the place a missing permission is held, by default', () => {
    const verdict = permissionGate(false, 'Purge queues');
    expect(verdict).toMatchObject({ kind: 'blocked' });
    expect(verdict.kind === 'blocked' && verdict.reason).toContain('"Purge queues" permission on this cluster.');
  });

  it('names the installation when the caller says the permission is held on Rahdar itself', () => {
    const verdict = permissionGate(false, 'Manage plugins', { scope: 'installation' });
    expect(verdict.kind === 'blocked' && verdict.reason).toContain('"Manage plugins" permission on this installation.');
    expect(verdict.kind === 'blocked' && verdict.reason).not.toContain('cluster');
  });

  it('offers the control while grants load, whatever the scope', () => {
    expect(permissionGate(false, 'Manage plugins', { loading: true, scope: 'installation' })).toEqual({
      kind: 'allowed',
      uncertain: false,
    });
  });

  it('names the permission and the owning team when a queue the caller can see does not allow it', () => {
    const verdict = permissionGate(false, 'Purge queues', {
      denial: { permission: 'subscription:purge', noun: 'subscription', owner: 'Orders' },
    });
    expect(verdict.kind === 'blocked' && verdict.reason).toBe(
      'You do not have the "Purge queues" permission (subscription:purge) on this subscription. Ask an admin of team Orders.',
    );
  });

  it('points at a platform administrator when no team owns the resource', () => {
    const verdict = permissionGate(false, 'Purge queues', {
      denial: { permission: 'subscription:purge', noun: 'subscription', owner: null },
    });
    expect(verdict.kind === 'blocked' && verdict.reason).toContain('Ask a platform administrator.');
  });
});

describe('a feature not yet established', () => {
  it('is offered, and says it is uncertain', () => {
    expect(permissionGate(true, 'Purge queues', { uncertain: true })).toEqual({ kind: 'allowed', uncertain: true });
  });
});
