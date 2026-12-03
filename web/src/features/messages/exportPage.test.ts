import { describe, expect, it } from 'vitest';

import { exportName, fromRow, toCsv, toJson, type ExportRecord } from './exportPage.ts';

const row = (over: Record<string, unknown> = {}): ExportRecord['row'] =>
  ({
    position: '42',
    partition: 3,
    type: 0,
    durable: true,
    priority: 0,
    timestamp: Date.UTC(2026, 11, 3, 10, 0, 0),
    expiration: 0,
    size: 12,
    bodyPreview: 'say "hi", twice',
    bodyTruncated: false,
    propertyCount: 0,
    headerCount: 2,
    redactions: [],
    tombstone: false,
    key: 'order-7',
    keyEncoding: 'TEXT',
    ...over,
  }) as ExportRecord['row'];

describe('exportPage', () => {
  it('writes exactly the records given, with key, partition, offset, time and headers', () => {
    const headers = [{ name: 'tenant', value: 'eu', encoding: 'TEXT' as const, masked: false }];
    const csv = toCsv([{ row: row(), headers }]).split('\r\n');
    expect(csv[0]).toBe('partition,offset,timestamp,key,keyEncoding,value,tombstone,size,headerCount,headers');
    expect(csv).toHaveLength(2);
    expect(csv[1]).toContain('"3","42","2026-12-03T10:00:00.000Z","order-7","TEXT","say ""hi"", twice"');
    expect(csv[1]).toContain('""tenant""');
  });

  it('writes a masked value as the marker it was served with, and a tombstone with no value', () => {
    const headers = [{ name: 'token', value: '[masked]', encoding: 'TEXT' as const, masked: true }];
    const json = JSON.parse(
      toJson([
        { row: row({ bodyPreview: '[masked]' }), headers },
        { row: row({ tombstone: true, bodyPreview: null }) },
      ]),
    );
    expect(json[0].value).toBe('[masked]');
    expect(json[0].headers[0]).toMatchObject({ name: 'token', masked: true });
    expect(json[1].value).toBe('');
    expect(json[1].headers).toBeNull();
  });

  it('prefers a decoded key and value over the raw preview', () => {
    const json = JSON.parse(
      toJson([
        {
          row: row(),
          decoded: { record: { id: 1 }, serialized: '{"id":1}' },
          decodedKey: { record: 'k' },
        },
      ]),
    );
    expect(json[0].value).toBe('{"id":1}');
    expect(json[0].key).toBe('"k"');
  });

  it('carries the headers and decoded values a browsed row holds, like a followed record', () => {
    const browsed = fromRow(
      row({
        headers: [{ name: 'tenant', value: 'eu', encoding: 'TEXT', masked: false }],
        decoded: { record: { id: 1 }, serialized: '{"id":1}' },
        decodedKey: { record: 'k' },
      }),
    );
    const json = JSON.parse(toJson([browsed]));
    expect(json[0].headers).toEqual([{ name: 'tenant', value: 'eu', encoding: 'TEXT', masked: false }]);
    expect(json[0].value).toBe('{"id":1}');
    expect(json[0].key).toBe('"k"');
    expect(toCsv([browsed])).toContain('""tenant""');
  });

  it('writes a queue row with no headers as nothing', () => {
    expect(JSON.parse(toJson([fromRow(row({ headers: null }))]))[0].headers).toBeNull();
  });

  it('writes a key or value a spreadsheet would run as a formula as text', () => {
    const csv = toCsv([
      { row: row({ key: '=HYPERLINK("http://x","y")', bodyPreview: '@SUM(A1)' }) },
      { row: row({ key: '-1+1', bodyPreview: '+cmd' }) },
    ]).split('\r\n');
    expect(csv[1]).toContain('"\'=HYPERLINK(""http://x"",""y"")"');
    expect(csv[1]).toContain('"\'@SUM(A1)"');
    expect(csv[2]).toContain('"\'-1+1","TEXT","\'+cmd"');
    // Numbers and times are not text a producer wrote.
    expect(csv[1]).toContain('"3","42","2026-12-03T10:00:00.000Z"');
  });

  it('names a file from the topic safely', () => {
    expect(exportName('group/orders v2', 'csv')).toBe('group-orders-v2-records.csv');
  });
});
