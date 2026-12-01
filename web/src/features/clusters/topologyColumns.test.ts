import { describe, expect, it } from 'vitest';

import { KAFKA_RACKS, KAFKA_TROUBLE, RABBIT_ALARM } from '../../test/topologyGraphs.ts';
import { rowsOf, sortTopology, topologyColumns } from './topologyColumns.tsx';

const NOW = Date.parse('2026-12-01T03:00:30Z');
const names = (rows: ReturnType<typeof rowsOf>) => rows.map((r) => r.node.name);

describe('topologyColumns', () => {
  it('states the node, its state, role and group, each load figure any node reports, then the declared facts', () => {
    const ids = topologyColumns(KAFKA_RACKS, NOW).map((c) => c.id);
    expect(ids.slice(0, 4)).toEqual(['node', 'state', 'role', 'group']);
    expect(ids).toContain('measure-memory');
    expect(ids).toContain('measure-voterLag');
    expect(ids.slice(-3)).toEqual(['fact-version', 'fact-rack', 'fact-listeners']);
  });

  it('keeps the node and its state when the window is narrow, and folds "normal" into "high"', () => {
    const columns = topologyColumns(RABBIT_ALARM, NOW);
    expect(columns.filter((c) => c.priority === 'essential').map((c) => c.id)).toEqual(['node', 'state']);
    expect(columns.find((c) => c.id === 'fact-listeners')?.priority).toBe('high');
  });

  it('writes a figure the system did not report as "Not reported", not zero', () => {
    const rows = rowsOf(KAFKA_RACKS);
    const memory = topologyColumns(KAFKA_RACKS, NOW).find((c) => c.id === 'measure-memory')!;
    expect(memory.accessor(rows[0])).toBe('Not reported');
    const controllerLag = topologyColumns(KAFKA_RACKS, NOW).find((c) => c.id === 'measure-voterLag')!;
    expect(controllerLag.accessor(rows[0])).toBe('Not reported');
    expect(controllerLag.accessor(rows[4])).toBe('12 records');
  });

  it('states the group that places a node', () => {
    expect(rowsOf(KAFKA_RACKS).map((r) => r.group)).toEqual([
      'Rack a',
      'Rack a',
      'Rack b',
      'Controller quorum',
      'Controller quorum',
      'Controller quorum',
    ]);
  });
});

describe('sortTopology', () => {
  const rows = rowsOf(KAFKA_TROUBLE);

  it("keeps the graph's order without a sort", () => {
    expect(sortTopology(rows, KAFKA_TROUBLE, undefined)).toBe(rows);
    expect(sortTopology(rows, KAFKA_TROUBLE, 'nothing')).toBe(rows);
  });

  it('sorts by a column, and descending with a leading minus', () => {
    expect(names(sortTopology(rows, KAFKA_TROUBLE, '-node'))[0]).toBe('controller-9');
    expect(names(sortTopology(rows, KAFKA_TROUBLE, 'state'))[0]).toBe('broker-3');
  });

  it('sorts a load figure by its number, with a figure not reported first', () => {
    const lag = names(sortTopology(rows, KAFKA_TROUBLE, 'measurevoterLag'));
    expect(lag.at(-1)).toBe('controller-10');
    expect(lag[0]).not.toBe('controller-10');
  });

  it('sorts a fact on the value the server gives to sort on', () => {
    expect(names(sortTopology(rows, KAFKA_TROUBLE, '-factrack'))[0]).toBe('broker-3');
  });
});
