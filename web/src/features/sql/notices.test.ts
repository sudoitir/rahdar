import { describe, expect, it } from 'vitest';

import { noticeLine } from './notices.ts';

describe('noticeLine', () => {
  it('shows the sentence the server wrote for a known code', () => {
    const message = 'orders is a classic queue; RabbitMQ can read only streams without taking messages.';
    expect(noticeLine({ code: 'NOT_BROWSABLE', message })).toBe(message);
  });

  it('falls back to what the code means when the server sent no sentence', () => {
    expect(noticeLine({ code: 'DEFAULT_EXCHANGE', message: '  ' })).toMatch(/default exchange/);
  });

  it.each(['BODY_TRUNCATED', 'BROWSE_WINDOW', 'NOT_BROWSABLE', 'DEFAULT_EXCHANGE', 'TIME_SECOND', 'SCAN_LARGE_TOPIC'])(
    'knows %s',
    (code) => {
      expect(noticeLine({ code, message: '' })).not.toMatch(/does not describe/);
    },
  );

  it('shows why a cluster was not read for a column it lacks', () => {
    const message = "This cluster's messages have no key; the query needs one.";
    expect(noticeLine({ code: 'LOG_COLUMN_ABSENT', message })).toBe(message);
    expect(noticeLine({ code: 'LOG_COLUMN_ABSENT', message: '' })).toMatch(/were not read/);
  });

  it('names an unknown code and never prints the object', () => {
    const line = noticeLine({ code: 'FROM_THE_FUTURE', message: 'raw words' });
    expect(line).toBe('A notice this version does not describe: FROM_THE_FUTURE.');
    expect(line).not.toContain('raw words');
  });
});
