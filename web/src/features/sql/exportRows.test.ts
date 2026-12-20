import { describe, expect, it } from 'vitest';

import { searchRowOf } from './planFixture.ts';
import { toCsv, toJson } from './exportRows.ts';

/** The cells of a CSV line, with the quotes of each quoted cell removed and doubled quotes undone. */
function cells(line: string): string[] {
  const out: string[] = [];
  let i = 0;
  while (i <= line.length) {
    if (line.charAt(i) === '"') {
      let cell = '';
      i += 1;
      while (i < line.length) {
        if (line.charAt(i) === '"' && line.charAt(i + 1) === '"') {
          cell += '"';
          i += 2;
        } else if (line.charAt(i) === '"') {
          i += 1;
          break;
        } else {
          cell += line.charAt(i);
          i += 1;
        }
      }
      out.push(cell);
    } else {
      const end = line.indexOf(',', i);
      out.push(line.slice(i, end < 0 ? undefined : end));
      i = end < 0 ? line.length + 1 : end;
    }
    i += 1;
  }
  return out;
}

function bodyCell(body: string): string {
  const [header, line] = toCsv([searchRowOf(1, { body })]).split('\r\n');
  return cells(line ?? '')[(header ?? '').split(',').indexOf('body')] ?? '';
}

describe('exportRows', () => {
  it.each([
    ['=', '=SUM(A1)'],
    ['+', '+1+1'],
    ['-', '-2+3'],
    ['@', '@cmd'],
    ['tab', '\tcmd'],
    ['carriage return', '\rcmd'],
  ])('writes a body starting with %s as text', (_name, body) => {
    expect(bodyCell(body)).toBe(`'${body}`);
  });

  it('leaves an ordinary body alone and doubles quotes', () => {
    expect(bodyCell('say "hi"')).toBe('say "hi"');
    expect(bodyCell('hello')).toBe('hello');
  });

  it('writes a timestamp outside the range of a date as the raw number instead of failing the export', () => {
    const [header, line] = toCsv([searchRowOf(1, { timestamp: 9e15 })]).split('\r\n');
    expect(cells(line ?? '')[(header ?? '').split(',').indexOf('timestamp')]).toBe('9000000000000000');
  });

  it('starts every row with its cluster and carries the same fields in JSON', () => {
    const rows = [searchRowOf(1, { clusterName: 'prod-eu', system: 'kafka' })];
    expect(toCsv(rows).split('\r\n')[0]).toMatch(/^cluster,system,/);
    expect(JSON.parse(toJson(rows))[0]).toMatchObject({ cluster: 'prod-eu', system: 'kafka' });
  });
});
