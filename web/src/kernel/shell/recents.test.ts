import { beforeEach, describe, expect, it } from 'vitest';

import { readRecents, recordRecent, type Recent } from './recents.ts';

const recent = (label: string, over: Partial<Recent> = {}): Recent => ({
  label,
  to: `/${label.toLowerCase()}`,
  search: {},
  kind: 'View · Observe',
  ...over,
});

describe('recents', () => {
  beforeEach(() => localStorage.clear());

  it('keeps the estate and each cluster apart', () => {
    recordRecent('estate', recent('Inbox', { kind: 'Estate · Activity' }));
    recordRecent('c1', recent('Topology'));
    recordRecent('c2', recent('Metrics'));

    expect(readRecents('estate').map((r) => r.label)).toEqual(['Inbox']);
    expect(readRecents('c1').map((r) => r.label)).toEqual(['Topology']);
    expect(readRecents('c2').map((r) => r.label)).toEqual(['Metrics']);
    expect(localStorage.getItem('as:recents:estate')).not.toBeNull();
  });

  it('lists the newest first, and one entry per label', () => {
    recordRecent('estate', recent('Inbox'));
    recordRecent('estate', recent('Approvals'));
    recordRecent('estate', recent('Inbox', { to: '/inbox?again' }));

    expect(readRecents('estate').map((r) => [r.label, r.to])).toEqual([
      ['Inbox', '/inbox?again'],
      ['Approvals', '/approvals'],
    ]);
  });

  it('holds eight at most, dropping the oldest', () => {
    for (let i = 0; i < 10; i += 1) recordRecent('estate', recent(`Page ${i}`));

    const labels = readRecents('estate').map((r) => r.label);
    expect(labels).toHaveLength(8);
    expect(labels[0]).toBe('Page 9');
    expect(labels).not.toContain('Page 1');
  });

  it('reads nothing from storage it cannot parse', () => {
    localStorage.setItem('as:recents:estate', '{not json');

    expect(readRecents('estate')).toEqual([]);
  });
});
