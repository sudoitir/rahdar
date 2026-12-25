import { describe, expect, it, vi } from 'vitest';

import type { components } from '../api/schema.d.ts';
import { changeMoments } from './useChartMoments.ts';

type Change = components['schemas']['AuditEventView'];
const change = (id: number, minute: number, over: Partial<Change> = {}): Change => ({
  id,
  ts: new Date(Date.UTC(2026, 0, 1, 14, minute)).toISOString(),
  action: 'PURGE_SUBSCRIPTION',
  targetType: 'SUBSCRIPTION',
  targetName: 'orders',
  username: 'ada',
  outcome: 'SUCCESS',
  dryRun: false,
  ...over,
});

describe('the changes on a chart', () => {
  it('say what was done, to what and by whom, and open the audit event', () => {
    const open = vi.fn();
    const [mark] = changeMoments([change(7, 3, { outcome: 'FAILURE' })], true, open);
    expect(mark.label).toBe('Purge subscription orders (failed) by ada');
    mark.open?.();
    expect(open).toHaveBeenCalledWith(7);
  });

  it('leave out what changed nothing, and the steps of a change', () => {
    const none = [
      change(4, 4, { dryRun: true }),
      change(3, 3, { outcome: 'REFUSED' }),
      change(2, 2, { parentId: 1 }),
      change(1, 1, { targetType: 'ALERT' }),
      change(0, 0, { action: 'sql.query.cluster' }),
    ];
    expect(changeMoments(none, true, vi.fn())).toEqual([]);
  });

  it('are one mark where the same thing went on, from when it began', () => {
    const sent = { action: 'SEND_MESSAGE' };
    const marks = changeMoments(
      [change(5, 30, sent), change(4, 9), change(3, 6, sent), change(2, 3, sent), change(1, 0, sent)],
      false,
      vi.fn(),
    );
    expect(marks.map((m) => m.label)).toEqual([
      'Send message 3 times by ada',
      'Purge subscription by ada',
      'Send message by ada',
    ]);
    expect(new Date(marks[0].at).getUTCMinutes()).toBe(0);
  });
});
