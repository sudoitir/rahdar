import { describe, expect, it } from 'vitest';

import { verdictWords } from './verdict.ts';

describe('a consumer-health verdict in words', () => {
  it('says a verdict that stops consumption in danger', () => {
    expect(verdictWords('STALLED')).toEqual({ label: 'Stalled', tone: 'danger' });
    expect(verdictWords('NO_CONSUMERS')).toEqual({ label: 'No consumers', tone: 'danger' });
    expect(verdictWords('BROKER_SLOW')).toEqual({ label: 'Slow consumer', tone: 'danger' });
  });

  it('warns of a backlog that is growing and stays neutral for the rest', () => {
    expect(verdictWords('STARVED').tone).toBe('warning');
    expect(verdictWords('FALLING_BEHIND').tone).toBe('warning');
    expect(verdictWords('HEALTHY')).toEqual({ label: 'Healthy', tone: 'neutral' });
    expect(verdictWords('INSUFFICIENT_DATA').label).toBe('Not measured');
  });

  it('says a verdict this build does not know is unrecognised, never raw', () => {
    expect(verdictWords('SOMETHING_NEW')).toEqual({ label: 'Unrecognised', tone: 'neutral' });
  });
});
