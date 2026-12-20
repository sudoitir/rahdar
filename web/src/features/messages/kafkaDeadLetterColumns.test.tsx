import { describe, expect, it } from 'vitest';

import type { DeadLetterDestination } from './api.ts';
import { kafkaDeadLetterColumns } from './kafkaDeadLetterColumns.tsx';
import { originWords, redrivenWords, sourceWords } from './kafkaDeadLetterWords.ts';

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

  it('tell a name match from one that headers confirmed', () => {
    const matched = destination({ source: 'convention', evidence: 'name', rule: '{origin}.dlq' });
    expect(sourceWords(matched)).toBe('Matched by name');
    expect(sourceWords({ ...matched, evidence: 'headers' })).toBe('Confirmed by headers');
    expect(column('source').accessor(matched)).toBe('Matched by name');
  });

  it('show the naming rule of a matched topic and None otherwise', () => {
    expect(column('rule').accessor(destination({ source: 'convention', rule: '{origin}-dlt' }))).toBe('{origin}-dlt');
    expect(column('rule').accessor(destination())).toBe('None');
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

  it('say where an origin was read from when the topic lists none', () => {
    const named = destination({ source: 'convention', origins: [], nameOrigin: 'kafka.topic/orders' });
    expect(originWords(named)).toBe("orders (from the topic's name)");
    expect(originWords({ ...named, nameOrigin: null })).toBe('Unknown');
    expect(originWords(destination({ source: 'operator', origins: [] }))).toBe("From each record's headers");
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
