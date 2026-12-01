import { describe, expect, it } from 'vitest';

import {
  beyondLimit,
  clusterTarget,
  edgeLabel,
  measureCellWords,
  measureFraction,
  measureValueWords,
  measureWords,
  nodeSentence,
  presenceChange,
  stateChange,
  unitWords,
} from './graphFacts.ts';
import {
  ARTEMIS_HEALTHY,
  KAFKA_RACKS,
  KAFKA_TROUBLE,
  RABBIT_SPLIT,
  edge,
  graph,
  measure,
} from '../../test/topologyGraphs.ts';

const GIB = 1024 ** 3;

describe('unitWords', () => {
  it('states bytes in IEC, a ratio as a percent, seconds as a duration, and counts with separators', () => {
    expect(unitWords('bytes', 512)).toBe('512 B');
    expect(unitWords('bytes', 1536)).toBe('1.5 KiB');
    expect(unitWords('bytes', 2.1 * GIB)).toBe('2.1 GiB');
    expect(unitWords('bytes', 40 * GIB)).toBe('40 GiB');
    expect(unitWords('ratio', 0.42)).toBe('42%');
    expect(unitWords('ratio', 0.052)).toBe('5.2%');
    expect(unitWords('ratio', 1.12)).toBe('112%');
    expect(unitWords('seconds', 45)).toBe('45s');
    expect(unitWords('seconds', 190_000)).toBe('2d 4h');
    expect(unitWords('seconds', 3_900)).toBe('1h 5m');
    expect(unitWords('count', 12_345)).toBe('12,345');
    expect(unitWords('records', 1)).toBe('1 record');
    expect(unitWords('records', 1200)).toBe('1,200 records');
  });
});

describe('measures', () => {
  it('reads "Not reported" with its reason, never zero', () => {
    const missing = measure({ key: 'memory', label: 'Memory', reason: 'The system does not report broker memory' });
    expect(measureValueWords(missing)).toBe('Not reported');
    expect(measureWords(missing)).toBe('Not reported: The system does not report broker memory');
    expect(measureFraction(missing)).toBeNull();
    expect(measureValueWords(measure({ key: 'leaders', label: 'Leaders', value: 0 }))).toBe('0');
  });

  it('says "at least" for a floor, and states a value past its limit as it is', () => {
    expect(measureValueWords(measure({ key: 'leaders', label: 'Topics', value: 2000, atLeast: true }))).toBe(
      'at least 2,000',
    );
    const over = measure({ key: 'memory', label: 'Memory', value: 3.5 * GIB, limit: 3.2 * GIB, unit: 'bytes' });
    expect(measureWords(over)).toBe('3.5 GiB of 3.2 GiB');
    expect(measureFraction(over)).toBeGreaterThan(1);
  });

  it('is beyond a ceiling above it and beyond a floor below it', () => {
    const free = measure({
      key: 'disk',
      label: 'Disk free',
      value: 1 * GIB,
      limit: 2 * GIB,
      limitKind: 'floor',
      unit: 'bytes',
    });
    expect(beyondLimit(free)).toBe(true);
    expect(beyondLimit({ ...free, value: 40 * GIB })).toBe(false);
    expect(beyondLimit(measure({ key: 'fds', label: 'FDs', value: 5, limit: 4 }))).toBe(true);
    expect(beyondLimit(measure({ key: 'fds', label: 'FDs', value: 5 }))).toBe(false);
  });

  it('says a floor as a minimum, with no bar toward it, and below it in words', () => {
    const free = measure({
      key: 'disk',
      label: 'Disk free',
      value: 41 * GIB,
      limit: 48 * 1024 ** 2,
      limitKind: 'floor',
      unit: 'bytes',
    });
    expect(measureWords(free)).toBe('41 GiB, minimum 48 MiB');
    expect(measureValueWords(free)).toBe('41 GiB free');
    expect(measureCellWords(free)).toBe('41 GiB, minimum 48 MiB');
    expect(measureValueWords({ ...free, value: 10 * 1024 ** 2 })).toBe('10 MiB, under minimum');
    expect(measureFraction(free)).toBeNull();
    expect(beyondLimit(free)).toBe(false);
  });

  it('says a reason once: not when it only repeats the value', () => {
    expect(measureWords(measure({ key: 'connections', label: 'Connections', reason: 'Not reported' }))).toBe(
      'Not reported',
    );
  });

  it('has a scale from a limit, or from a ratio itself, and none otherwise', () => {
    expect(measureFraction(measure({ key: 'fds', label: 'FDs', value: 256, limit: 1024 }))).toBe(0.25);
    expect(measureFraction(measure({ key: 'disk', label: 'Disk', value: 0.4, unit: 'ratio' }))).toBe(0.4);
    expect(measureFraction(measure({ key: 'leaders', label: 'Leaders', value: 9 }))).toBeNull();
  });
});

describe('words', () => {
  it('names a box with its role, group, state and reason', () => {
    expect(nodeSentence(KAFKA_TROUBLE, KAFKA_TROUBLE.nodes[2])).toBe(
      'broker-3, Broker. In Rack b. Not reached. Connection refused on broker-3:9092',
    );
  });

  it('keeps a chip short: a count for a line in step, a sign and a count for one in trouble', () => {
    expect(
      edgeLabel(edge({ from: 'a', to: 'b', kind: 'co-replication', words: '179 shared partitions', count: 179 })),
    ).toBe('179');
    expect(edgeLabel(edge({ from: 'a', to: 'b', kind: 'shovel', words: 'shovel running' }))).toBe('shovel running');
    const warn = edgeLabel(
      edge({
        from: 'a',
        to: 'b',
        kind: 'co-replication',
        words: '179 shared partitions, 179 with a copy out of sync',
        tone: 'warn',
        count: 179,
      }),
    );
    expect(warn).toBe(String.fromCodePoint(0x26a0) + ' 179');
    expect(
      edgeLabel(edge({ from: 'a', to: 'b', kind: 'partition', words: 'partitioned', tone: 'danger', broken: true })),
    ).toBe(String.fromCodePoint(0x2715));
    expect(warn.length).toBeLessThan(8);
  });

  it("splits a path relative to the cluster into the router's address and its search", () => {
    expect(clusterTarget('c1', 'kafka/partitions?topic=orders')).toEqual({
      to: '/clusters/c1/kafka/partitions',
      search: { topic: 'orders' },
    });
    expect(clusterTarget('c1', 'kafka/brokers/2/config').search).toEqual({});
  });
});

describe('what a screen reader hears', () => {
  it("announces nodes that appear or disappear, and the chosen node's new state", () => {
    const fewer = { ...RABBIT_SPLIT, nodes: RABBIT_SPLIT.nodes.slice(1) };
    expect(presenceChange(RABBIT_SPLIT, fewer)).toBe('rabbit@r1 is gone.');
    expect(presenceChange(fewer, RABBIT_SPLIT)).toBe('rabbit@r1 appeared.');
    expect(presenceChange(KAFKA_RACKS, KAFKA_RACKS)).toBeNull();
    expect(stateChange(KAFKA_RACKS, KAFKA_TROUBLE, 'kafka:broker:3')).toBe('broker-3: Not reached.');
    expect(stateChange(KAFKA_RACKS, KAFKA_RACKS, 'kafka:broker:3')).toBeNull();
    expect(stateChange(ARTEMIS_HEALTHY, ARTEMIS_HEALTHY, null)).toBeNull();
    expect(presenceChange(graph({ system: 'kafka' }), graph({ system: 'kafka' }))).toBeNull();
  });
});
