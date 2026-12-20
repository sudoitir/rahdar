import { describe, expect, it, vi } from 'vitest';

import { LEGACY, PROD_EU, PROD_US } from './planFixture.ts';
import {
  NARROW_NOTE,
  optionsFor,
  positionIn,
  SAMPLED_NOTE,
  SUBSCRIPTION_LIMIT,
  type CompletionData,
} from './completion.ts';

function dataWith(overrides: Partial<CompletionData> = {}): CompletionData {
  return {
    catalogue: {
      columns: [
        { name: 'status', type: 'string', systems: ['kafka', 'artemis'], pushdown: false, description: 'The status.' },
      ],
      functions: [{ name: 'lower', signature: 'lower(x)', description: 'Lower case.' }],
      keywords: ['SELECT'],
      wildcards: [],
      examples: [],
    },
    clusters: [
      { cluster: PROD_EU, readable: true },
      { cluster: PROD_US, readable: true },
      { cluster: LEGACY, readable: false },
    ],
    subscriptions: vi.fn(async () => ['orders.in', 'orders.out']),
    fields: vi.fn(async () => ({
      items: [{ label: 'orderId', detail: 'string', masked: false }],
      sampled: 3,
      clusters: 1,
    })),
    scope: () => null,
    source: () => 'orders.*',
    ...overrides,
  };
}

describe('positionIn', () => {
  it('reads the context from the token before the cursor', () => {
    expect(positionIn('SELECT * FROM ord')).toEqual({ kind: 'from', prefix: 'ord' });
    expect(positionIn('SELECT * FROM "ord')).toEqual({ kind: 'from', prefix: 'ord' });
    expect(positionIn("SELECT * FROM x WHERE cluster = 'pr")).toEqual({ kind: 'cluster', prefix: 'pr', quoted: true });
    expect(positionIn("SELECT * FROM x WHERE cluster IN ('a', ")).toEqual({
      kind: 'cluster',
      prefix: '',
      quoted: false,
    });
    expect(positionIn('SELECT * FROM x WHERE system = ')).toEqual({ kind: 'system', prefix: '', quoted: false });
    expect(positionIn('SELECT * FROM x WHERE props.ord')).toEqual({ kind: 'names', field: 'PROPERTY', prefix: 'ord' });
    expect(positionIn('SELECT * FROM x WHERE headers.')).toEqual({ kind: 'names', field: 'HEADER', prefix: '' });
    expect(positionIn("SELECT * FROM x WHERE body->>'$.cust")).toEqual({
      kind: 'names',
      field: 'JSON_PATH',
      prefix: '$.cust',
    });
    expect(positionIn("SELECT * FROM x WHERE status = 'FA")).toEqual({
      kind: 'value',
      field: 'status',
      prefix: 'FA',
      quoted: true,
    });
    expect(positionIn('SELECT * FROM x WHERE sta')).toEqual({ kind: 'general', prefix: 'sta' });
  });
});

describe('optionsFor', () => {
  it('offers the subscriptions after FROM, and says to narrow past the limit', async () => {
    const many = Array.from({ length: SUBSCRIPTION_LIMIT + 20 }, (_, i) => `q.${i}`);
    const out = await optionsFor({ kind: 'from', prefix: '' }, dataWith({ subscriptions: async () => many }));
    expect(out).toHaveLength(SUBSCRIPTION_LIMIT + 1);
    expect(out?.at(-1)?.label).toBe(NARROW_NOTE);
  });

  it('reads only the clusters in scope for the subscriptions', async () => {
    const subscriptions = vi.fn(async () => []);
    await optionsFor({ kind: 'from', prefix: '' }, dataWith({ subscriptions, scope: () => ['c-eu'] }));
    expect(subscriptions).toHaveBeenCalledWith(['c-eu']);
  });

  it('lists a cluster the viewer cannot read with its reason', async () => {
    const out = (await optionsFor({ kind: 'cluster', prefix: '', quoted: false }, dataWith())) ?? [];
    expect(out.find((o) => o.label === 'qa-legacy')?.detail).toBe('No read permission');
    expect(out.find((o) => o.label === 'prod-eu')?.apply).toBe("'prod-eu'");
  });

  it('offers key, partition and offset only when a log system is in scope', async () => {
    const withLog = {
      catalogue: {
        ...dataWith().catalogue!,
        columns: [
          { name: 'key', type: 'string', systems: ['kafka'], pushdown: false, description: 'The key.' },
          { name: 'offset', type: 'number', systems: ['kafka', 'rabbitmq'], pushdown: false, description: 'Offset.' },
          { name: 'size', type: 'number', systems: ['kafka', 'artemis'], pushdown: true, description: 'Size.' },
        ],
      },
    } as Partial<CompletionData>;
    const labels = async (scope: string[] | null) =>
      ((await optionsFor({ kind: 'general', prefix: 'k' }, dataWith({ ...withLog, scope: () => scope }))) ?? [])
        .filter((o) => o.type === 'property')
        .map((o) => o.label);

    expect(await labels(null)).toEqual(['key', 'offset', 'size']);
    expect(await labels(['c-eu'])).toEqual(['key', 'offset', 'size']);
    expect(await labels(['c-us'])).toEqual(['size']);
  });

  it('offers the four systems', async () => {
    const out = (await optionsFor({ kind: 'system', prefix: '', quoted: false }, dataWith())) ?? [];
    expect(out.map((o) => o.label)).toEqual(['kafka', 'artemis', 'activemq', 'rabbitmq']);
  });

  it('ends a sampled section with the sampled note, and shows masked values as returned', async () => {
    const fields = vi.fn(async () => ({
      items: [
        { label: 'orderId', detail: 'string', masked: false },
        { label: '••••••', detail: 'string', masked: true },
      ],
      sampled: 2,
      clusters: 1,
    }));
    const out =
      (await optionsFor({ kind: 'value', field: 'props.token', prefix: '', quoted: true }, dataWith({ fields }))) ?? [];
    expect(fields).toHaveBeenCalledWith({
      from: 'orders.*',
      clusterIds: null,
      kind: 'VALUE',
      field: 'props.token',
      prefix: '',
    });
    expect(out.map((o) => o.label)).toEqual(['orderId', '••••••', SAMPLED_NOTE]);
    expect(out[1]?.detail).toBe('Masked');
  });

  it('offers columns, functions and keywords for a typed word, and nothing for an empty one', async () => {
    const data = dataWith();
    expect((await optionsFor({ kind: 'general', prefix: 'sta' }, data))?.map((o) => o.label)).toEqual(
      expect.arrayContaining(['status', 'lower(', 'SELECT', 'props.']),
    );
    expect(await optionsFor({ kind: 'general', prefix: '' }, data)).toBeNull();
  });
});

describe('positionIn on long input', () => {
  it('reads an operator, a list and a value, and finishes fast on adversarial text', () => {
    expect(positionIn("SELECT * FROM t WHERE cluster NOT IN ('a', 'b', c")).toEqual({
      kind: 'cluster',
      prefix: 'c',
      quoted: false,
    });
    expect(positionIn("WHERE system = 'ka")).toEqual({ kind: 'system', prefix: 'ka', quoted: true });
    expect(positionIn("WHERE body ->> 'a' >= 5")).toEqual({
      kind: 'value',
      field: "body->>'a'",
      prefix: '5',
      quoted: false,
    });
    const started = performance.now();
    const long = 200_000;
    for (const text of [
      'cluster'.repeat(long / 7),
      `cluster =${' '.repeat(long)}x'`,
      `cluster IN (${'a, '.repeat(long / 3)}')`,
      `x${' '.repeat(long)}=${' '.repeat(long)}'`,
      'a'.repeat(long) + ' ',
      'cluster='.repeat(long / 8) + ')',
    ]) {
      positionIn(text);
    }
    expect(performance.now() - started).toBeLessThan(2000);
  });
});
