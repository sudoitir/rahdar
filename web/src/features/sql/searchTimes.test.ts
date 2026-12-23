import { afterEach, describe, expect, it } from 'vitest';

import { AUTO, setDisplayZone } from '../../kernel/time/timezone.ts';
import type { SearchRow } from './api.ts';
import { instantLabel, summaryOf } from './columns.ts';

afterEach(() => setDisplayZone(AUTO));

describe('the times of a search', () => {
  it('are in the display zone of every other page, or in UTC where that was chosen', () => {
    setDisplayZone('Asia/Tehran');
    const at = Date.UTC(2026, 11, 23, 0, 18, 39);
    expect(instantLabel(at, 'local')).toBe('23 Dec 03:48:39');
    expect(instantLabel(at, 'utc')).toBe('23 Dec 00:18:39');
  });
});

describe('the summary of a record', () => {
  const row = (reason: string, body: string | null) => ({ decoded: { reason }, body }) as SearchRow;

  it('is its text where only the schema id is missing', () => {
    expect(summaryOf(row('no-schema-id', '{"orderId":1}'))).toBe('{"orderId":1}');
  });

  it('says why there is nothing to read', () => {
    expect(summaryOf(row('no-schema-id', null))).toBe('Not decoded: no-schema-id');
    expect(summaryOf(row('schema 42 not found', '\u0000'))).toBe('Not decoded: schema 42 not found');
  });
});
