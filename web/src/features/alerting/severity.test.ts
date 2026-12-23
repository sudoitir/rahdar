import { describe, expect, it } from 'vitest';
import { artemisOnlyNote, unavailableOn } from './severity.ts';

describe('what a rule can watch on each system', () => {
  it.each(['artemis', 'kafka', 'rabbitmq', 'activemq'])('offers setup risk on %s', (system) => {
    expect(unavailableOn(system, 'SETUP_RISK')).toBe(false);
  });

  it('keeps configuration drift to Artemis, and names the system in words', () => {
    expect(unavailableOn('artemis', 'CONFIG_DRIFT')).toBe(false);
    expect(unavailableOn('activemq', 'CONFIG_DRIFT')).toBe(true);
    expect(artemisOnlyNote('activemq')).toContain('unavailable on ActiveMQ Classic');
  });
});
