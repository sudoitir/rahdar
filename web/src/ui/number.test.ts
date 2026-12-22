import { describe, expect, it } from 'vitest';

import { cellText } from './table/measurement.ts';
import { findRows } from './table/gridFind.ts';
import type { Column } from './table/columns.ts';
import { formatCompact, formatNumber, formatPercent, formatTenths } from './number.ts';

const SOURCES = import.meta.glob<string>('/src/**/*.{ts,tsx}', { query: '?raw', import: 'default', eager: true });

describe('the one way a number is written', () => {
  it('groups a count, keeps one decimal of a measure and shortens a figure with no room', () => {
    expect(formatNumber(388_988)).toBe('388,988');
    expect(formatNumber(7)).toBe('7');
    expect(formatTenths(1202.46)).toBe('1,202.5');
    expect(formatCompact(12_000)).toBe('12k');
    expect(formatPercent(0.125)).toBe('12.5%');
  });

  it('groups the counts of a table, and no name that happens to be a number', () => {
    expect(cellText(388_988, 'number')).toBe('388,988');
    expect(cellText(0, 'number')).toBe('0');
    expect(cellText(388_988, 'identifier')).toBe('388988');
    expect(cellText(null, 'number')).toBe('');
  });

  it('finds a count typed with its commas or without them', () => {
    const columns: Column<{ n: number }>[] = [
      { id: 'n', header: 'Messages', accessor: (r) => r.n, kind: 'number', priority: 'high' },
    ];
    expect(findRows(columns, [{ n: 12 }, { n: 388_988 }], '388,9')).toEqual([1]);
    expect(findRows(columns, [{ n: 12 }, { n: 388_988 }], '388988')).toEqual([1]);
  });

  it('is the only place that formats one', () => {
    const own = /\.toLocaleString\(|Intl\.NumberFormat/;
    const offenders = Object.entries(SOURCES)
      .filter(([path, text]) => !/\.test\.tsx?$/.test(path) && path !== '/src/ui/number.ts' && own.test(text))
      .map(([path]) => path);
    expect(offenders).toEqual([]);
  });
});
