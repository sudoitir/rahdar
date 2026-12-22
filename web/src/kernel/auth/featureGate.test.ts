import { describe, expect, it } from 'vitest';

import { ledger } from '../../test/features.ts';
import { featureStatus } from '../shell/useClusterFeature.ts';
import { featureGate } from './featureGate.ts';

const REFUSED = {
  'routing.manage': { state: 'REFUSED', reason: 'The broker refused this.' },
  'messages.purge': 'AVAILABLE',
} as const;

describe('a feature the broker refuses the account', () => {
  const status = featureStatus(ledger(REFUSED), 'routing.manage', 'c1');

  it('is offered, and says why it cannot be used and where the grant is', () => {
    expect(status.visible).toBe(true);
    expect(status.uncertain).toBe(false);
    expect(featureGate(status, true, 'Change diverts')).toEqual({
      kind: 'blocked',
      reason: 'The broker refused this.',
      link: {
        label: 'See what to grant',
        to: '/clusters/c1/settings?tab=supported-features&feature=routing.manage',
      },
    });
  });

  it('says the missing permission first, since the grant would not help this reader', () => {
    expect(featureGate(status, false, 'Change diverts')).toMatchObject({
      kind: 'blocked',
      reason: expect.stringContaining('Change diverts'),
    });
  });

  it('is told while the grants load, because the ledger has said it', () => {
    expect(featureGate(status, false, 'Change diverts', { loading: true })?.kind).toBe('blocked');
  });

  it('says nothing about another feature of the cluster', () => {
    expect(featureGate(featureStatus(ledger(REFUSED), 'messages.purge', 'c1'), true, 'Purge')?.kind).toBe('allowed');
  });
});
