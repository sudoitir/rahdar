import { describe, expect, it } from 'vitest';

import { echoOf } from './queryEcho.ts';

describe('echoOf', () => {
  it('starts at WHERE when the query has one', () => {
    expect(echoOf("SELECT *\n  FROM orders\n  WHERE status = 'FAILED'  LIMIT 5")).toBe(
      "WHERE status = 'FAILED' LIMIT 5",
    );
  });

  it('starts at SELECT when it has none, on one line', () => {
    expect(echoOf('SELECT *\nFROM orders')).toBe('SELECT * FROM orders');
  });
});
