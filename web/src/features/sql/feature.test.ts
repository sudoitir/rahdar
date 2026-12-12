import { describe, expect, it } from 'vitest';

import { navGroups } from '../../kernel/registry.ts';
import { ledger } from '../../test/features.ts';
import { sqlFeature } from './feature.ts';

describe('the SQL console feature', () => {
  const labels = (states: Parameters<typeof ledger>[0]) =>
    navGroups([sqlFeature], ledger(states)).flatMap((g) => g.items.map((i) => i.label));

  it('is offered on every system whose cluster can read messages, and where that is not yet known', () => {
    expect(labels({ sql: 'AVAILABLE' })).toContain('SQL Console');
    expect(labels({ sql: 'UNKNOWN' })).toContain('SQL Console');
    expect(labels({ sql: 'UNAVAILABLE' })).not.toContain('SQL Console');
  });

  it('contributes the message index to Artemis clusters only', () => {
    const index = sqlFeature.slots?.['settings.sections']?.find((s) => s.id === 'sql-index');
    expect(index?.feature).toBe('sql.index');
  });
});
