import { describe, expect, it } from 'vitest';

import type { MessageSummaryView } from './api.ts';
import { bodyOf, fieldsOf, restOf, sharedFields } from './recordFields.ts';

const AT = Date.parse('2026-12-18T14:07:19Z');

const record = (body: object, over: Partial<MessageSummaryView> = {}) =>
  ({
    position: '1',
    key: 'ord-1',
    timestamp: AT,
    bodyPreview: JSON.stringify(body),
    bodyTruncated: false,
    ...over,
  }) as MessageSummaryView;

const order = (key: string, id: string, amount: number) =>
  record(
    {
      orderId: key,
      placedAt: '2026-12-18T14:07:19.100Z',
      status: 'paid',
      customer: { id },
      total: { amount },
      lines: [{ sku: 'A' }],
    },
    { key },
  );

describe('the fields the records of a page share', () => {
  const page = [order('ord-1', 'cus-1', 100), order('ord-2', 'cus-2', 2_500)];

  it('are columns in the order of the body, without the key, the time of writing and what is in a list', () => {
    expect(sharedFields(page).map((f) => f.path)).toEqual(['status', 'customer.id', 'total.amount']);
  });

  it('are named by their path where the name alone does not say whose they are', () => {
    expect(sharedFields(page).map((f) => f.name)).toEqual(['status', 'customer.id', 'amount']);
    const both = [record({ customer: { country: 'NL' }, ship: { country: 'NL' } })];
    expect(sharedFields(both).map((f) => f.name)).toEqual(['customer.country', 'ship.country']);
  });

  it('are figures only when every record has a number', () => {
    expect(sharedFields(page).find((f) => f.path === 'total.amount')?.numeric).toBe(true);
    const mixed = [record({ ref: 12 }), record({ ref: 'x-12' })];
    expect(sharedFields(mixed)[0].numeric).toBe(false);
  });

  it('leave out a field that few records have, which the row still counts', () => {
    const rare = record({ status: 'paid', note: 'gift' });
    const rows = [rare, record({ status: 'paid' }), record({ status: 'placed' })];
    const shared = sharedFields(rows);
    expect(shared.map((f) => f.path)).toEqual(['status']);
    expect(restOf(rare, shared).map((f) => f.path)).toEqual(['note']);
  });

  it('are cut where the server says that the list holds only the start of the body, and nowhere else', () => {
    const start = `{"status":"paid","note":"${'x'.repeat(300)}`.slice(0, 200);
    const long = record({}, { bodyPreview: start, bodyTruncated: true });
    expect(bodyOf(long).cut).toBe(true);
    expect(fieldsOf(long).at(-1)?.value).toMatch(/x…$/);
    // A body that happens to be exactly as long as the most a list carries is whole.
    expect(bodyOf(record({}, { bodyPreview: 'y'.repeat(200) }))).toEqual({ text: 'y'.repeat(200), cut: false });
  });

  it('are read from what the schema decoded, which is whole, rather than from the bytes', () => {
    const decoded = { record: { status: 'paid' } } as unknown as MessageSummaryView['decoded'];
    const avro = record({}, { bodyPreview: 'AAAAAAE=', bodyTruncated: true, decoded });
    expect(bodyOf(avro)).toEqual({ text: '{"status":"paid"}', cut: false });
    expect(fieldsOf(avro).map((f) => f.path)).toEqual(['status']);
  });

  it('are none in a body a rule replaced by its marker, which only begins as a list does', () => {
    expect(fieldsOf(record({}, { bodyPreview: '[redacted card data]' }))).toEqual([]);
  });

  it('are none where the bodies are not JSON', () => {
    expect(sharedFields([record({}, { bodyPreview: 'plain text' })])).toEqual([]);
  });
});
