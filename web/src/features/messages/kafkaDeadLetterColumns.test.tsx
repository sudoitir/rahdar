import { describe, expect, it } from 'vitest';

import type { DeadLetterDestination } from './api.ts';
import { kafkaDeadLetterColumns } from './kafkaDeadLetterColumns.tsx';
import { originWords, redrivenWords } from './kafkaDeadLetterWords.ts';

const destination = (over: Partial<DeadLetterDestination> = {}): DeadLetterDestination => ({
  id: 'kafka.topic/orders.dlt',
  kind: 'kafka.topic',
  kindLabel: { singular: 'Topic', plural: 'Topics' },
  name: 'orders.dlt',
  purpose: 'dead-letter',
  subscriptions: [],
  source: 'broker',
  origins: ['kafka.topic/orders'],
  depth: 1200,
  redrivenThrough: [],
  mappingId: null,
  ...over,
});

const column = (id: string) => {
  const found = kafkaDeadLetterColumns('k1').find((c) => c.id === id);
  if (!found) throw new Error(id);
  return found;
};

describe('the Kafka dead-letter columns', () => {
  it('say who named the topic in words, and pass an unknown source through', () => {
    expect(column('source').accessor(destination())).toBe('Declared by the broker');
    expect(column('source').accessor(destination({ source: 'operator' }))).toBe('Mapped by an operator');
    expect(column('source').accessor(destination({ source: 'other' as never }))).toBe('other');
  });

  it('never write an unknown depth as 0', () => {
    expect(column('depth').accessor(destination({ depth: null }))).toBe('Not known');
    expect(column('depth').accessor(destination({ depth: 0 }))).toBe('0');
    expect(column('depth').accessor(destination())).toBe((1200).toLocaleString());
  });

  it('name the origins by topic, and say when none is known', () => {
    expect(originWords(destination({ origins: ['kafka.topic/a', 'kafka.topic/b'] }))).toBe('a, b');
    expect(originWords(destination({ origins: [] }))).toBe('None known');
    expect(column('origins').accessor(destination({ origins: [] }))).toBe('None known');
  });

  it('say how far a re-drive went per partition, and that none has gone yet', () => {
    expect(redrivenWords(destination())).toBe('Not re-driven yet');
    expect(
      redrivenWords(
        destination({
          redrivenThrough: [
            { partition: 0, offset: 1500 },
            { partition: 1, offset: 7 },
          ],
        }),
      ),
    ).toBe(`partition 0 to offset ${(1500).toLocaleString()}, partition 1 to offset 7`);
  });
});
