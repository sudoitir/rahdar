import { describe, expect, it } from 'vitest';

import { clustersOf, panelRead, type Panel } from './api.ts';
import { boardIn, fileName, fileOf } from './boardFile.ts';
import { BOARD_METRICS, exact, exactly, matcherOf, metricOf, short, titleOf, toneOf } from './metrics.ts';
import { freeName, panelOf, readyBoards } from './ready.ts';
import { validateBoardSearch } from './search.ts';

const clusters = [
  { id: 'k1', name: 'us-east', system: { id: 'kafka', name: 'Apache Kafka' } },
  { id: 'r1', name: 'ap-south', system: { id: 'rabbitmq', name: 'RabbitMQ' } },
] as never;

describe('the ready-made boards', () => {
  it('are one of everything and one for each system there is', () => {
    expect(readyBoards(clusters).map((b) => b.id)).toEqual(['all', 'kafka', 'rabbitmq']);
    const rabbit = readyBoards(clusters).at(-1)!;
    expect(rabbit.panels.every((p) => p.clusters?.join() === 'r1')).toBe(true);
  });

  it('are one board where there is one system: the second would say the same', () => {
    expect(readyBoards([clusters[0]]).map((b) => b.id)).toEqual(['all']);
  });
});

describe('a name for a copy', () => {
  it('takes the first number that is free, whatever the case', () => {
    expect(freeName('Orders', [])).toBe('Orders');
    expect(freeName('Orders', ['orders', 'Orders 2'])).toBe('Orders 3');
  });

  it('stays within the 80 characters the server takes', () => {
    const long = 'x'.repeat(80);
    expect(freeName(long, ['x'.repeat(74)]).length).toBeLessThanOrEqual(80);
  });
});

describe('a board as a file', () => {
  const board = { id: 'b', name: 'Order flow', range: '6h', panels: [panelOf({ id: 'a', kind: 'CHART' })] };

  it('comes back as it went, and private', () => {
    expect(boardIn(fileOf(board))).toEqual({
      name: board.name,
      range: board.range,
      panels: board.panels,
      audience: 'PRIVATE',
    });
  });

  it.each(['', 'null', '[]', '{"name":"x"}', '{"format":"board/2","name":"x","range":"6h","panels":[]}'])(
    'is not read from %j',
    (text) => expect(boardIn(text)).toBeUndefined(),
  );

  it('is named after the board', () => {
    expect(fileName('Order flow / EU', 'json')).toBe('order-flow-eu.json');
    expect(fileName('???', 'csv')).toBe('board.csv');
  });
});

describe('a panel', () => {
  const panel = panelOf({ id: 'a', kind: 'CHART', splitBy: 'SUBSCRIPTION', name: 'orders' });

  it('is titled by what it asks for unless it has a title', () => {
    expect(titleOf(panel)).toBe('Messages waiting by subscription · orders');
    expect(titleOf({ ...panel, kind: 'TOP' })).toBe('Messages waiting, largest subscriptions · orders');
    expect(titleOf({ ...panel, title: 'Mine' })).toBe('Mine');
    expect(titleOf(panelOf({ id: 'b', kind: 'ALERTS' }))).toBe('Firing alerts');
  });

  it('names the worse of the limits a value reached, and counts down where fewer is worse', () => {
    const limits = { warnAt: 10, criticalAt: 20 };
    expect([9, 10, 20, null].map((v) => toneOf({ ...panel, ...limits }, v))).toEqual([
      undefined,
      'warning',
      'danger',
      undefined,
    ]);
    const consumers = { ...panel, metric: 'openbroker.consumer.count', warnAt: 2, criticalAt: 0 };
    expect([3, 2, 0].map((v) => toneOf(consumers, v))).toEqual([undefined, 'warning', 'danger']);
  });

  it('offers only what has a history, and still names what an older board asks for', () => {
    expect(BOARD_METRICS.map((m) => m.id)).not.toContain('openbroker.scheduled');
    expect(metricOf('openbroker.scheduled').label).toBe('Messages scheduled');
  });

  it('writes a slow rate as what it is and never as nothing', () => {
    const rate = metricOf('openbroker.enqueued');
    expect(short(rate)(0.004)).toContain('0.004');
    expect(exact(rate, 0.25)).toContain('0.25');
  });

  it('reads the one cluster its page is narrowed to, or says it is about others', () => {
    expect(clustersOf(panel, undefined)).toEqual([]);
    expect(clustersOf(panel, 'k1')).toEqual(['k1']);
    expect(clustersOf({ ...panel, clusters: ['r1'] }, 'k1')).toBeNull();
  });

  it('asks a figure for its total, and a top list for no earlier window', () => {
    const time = { from: 'a', to: 'b', live: false } as never;
    const figure = panelRead({ ...panel, kind: 'FIGURE', compare: true }, time, undefined);
    expect(figure.path).toContain('splitBy=TOTAL');
    expect(figure.path).toContain('compare=true');
    expect(panelRead({ ...panel, kind: 'TOP', compare: true }, time, undefined).path).toContain('compare=false');
    const split: Panel = { ...panel, kind: 'CHART', splitBy: 'CLUSTER', compare: true };
    expect(panelRead(split, time, undefined).path).toContain('compare=false');
    expect(panelRead({ ...panel, clusters: ['r1'] }, time, 'k1').enabled).toBe(false);
  });
});

describe('the name a panel asks for', () => {
  it.each([
    ['order', 'eu.Orders.in', true],
    ['eu.*', 'us.eu.orders', false],
    ['*.in', 'eu.orders.in', true],
    ['ab*ba', 'aba', false],
    [exactly('orders'), 'orders', true],
    [exactly('orders'), 'orders.eu', false],
  ])('%s against %s is %s', (wanted, name, fits) => {
    expect(matcherOf(wanted)?.(name)).toBe(fits);
  });
  it('asks for nothing without a name', () => expect(matcherOf(' ')).toBeUndefined());
});

describe("a board's address", () => {
  it('keeps a whole window and drops half of one', () => {
    expect(validateBoardSearch({ edit: true, cluster: 'k1', range: '6h' })).toEqual({
      edit: true,
      cluster: 'k1',
      range: '6h',
    });
    expect(validateBoardSearch({ from: '2026-01-01T00:00:00Z', edit: 'yes' })).toEqual({});
  });
});
