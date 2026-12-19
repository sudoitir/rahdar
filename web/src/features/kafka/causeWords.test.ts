import { describe, expect, it } from 'vitest';

import { causeOf } from './causeWords.tsx';

describe('a cause in words', () => {
  it('reads a Java exception as its meaning, with the short class name second', () => {
    expect(causeOf('org.apache.kafka.common.errors.SecurityDisabledException: No Authorizer is configured.')).toEqual({
      plain: 'The cluster has no authorizer.',
      technical: 'SecurityDisabledException',
    });
    expect(causeOf('a.b.CustomException: it broke')).toEqual({ plain: 'it broke', technical: 'CustomException' });
    expect(causeOf('a.b.CustomError')).toEqual({ plain: 'CustomError', technical: 'CustomError' });
  });

  it('leaves text that is not an exception as it is', () => {
    expect(causeOf('connect:8083 answered 409.')).toEqual({ plain: 'connect:8083 answered 409.' });
    expect(causeOf('Plain.Sentence here')).toEqual({ plain: 'Plain.Sentence here' });
  });

  it('answers a very long input at once', () => {
    const long = `${'a.'.repeat(50_000)}Bad Name: ${'x'.repeat(50_000)}`;
    const started = performance.now();
    expect(causeOf(long).technical).toBeUndefined();
    expect(performance.now() - started).toBeLessThan(500);
  });
});
