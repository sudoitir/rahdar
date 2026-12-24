import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { firesOn, subjectOf } from './alerts.ts';
import type { FiringAlert } from './api.ts';
import { happeningsOf } from './happenings.ts';
import { clockOf, floorEnd, lowerFirst, type Stand } from './readings.ts';
import {
  causeOf,
  leadOf,
  placeOf,
  sentenceOf,
  stateOf,
  steadyOf,
  troubleOf,
  unwellOf,
  type ClusterState,
  type SilentNode,
  type TroubledCluster,
} from './trouble.ts';

const well: ClusterState = { name: 'payments', level: 'OK', reachability: 'REACHABLE', answered: 6, total: 6 };

describe('what may be called healthy', () => {
  it('is only a cluster that was read whole and found well', () => {
    expect(unwellOf(well)).toBeUndefined();
  });

  it.each<[Partial<ClusterState>, string]>([
    [{ reachability: 'UNREACHABLE', level: 'UNKNOWN', answered: 0 }, 'payments does not answer'],
    [{ reachability: 'NEVER_CONTACTED', level: 'UNKNOWN', answered: 0 }, 'payments has not been read yet'],
    [{ reachability: 'PARTIAL', answered: 5 }, '1 of 6 nodes of payments do not answer'],
    [{ level: 'CRITICAL' }, 'payments is in a critical state'],
    [{ level: 'DEGRADED' }, 'payments is degraded'],
    [{ level: 'UNKNOWN' }, 'The health of payments is unknown'],
  ])('is not %j', (state, words) => {
    expect(unwellOf({ ...well, ...state })?.words).toBe(words);
  });
});

const alert = (over: Partial<FiringAlert>): FiringAlert => ({
  seq: 1,
  ruleId: 'r',
  clusterId: 'c1',
  ruleName: 'Backlog growing',
  subjectKey: 'subscription:orders',
  severity: 'WARNING',
  startedAt: '2026-12-18T14:00:00Z',
  ...over,
});

const stand = (over: Partial<Stand> = {}): Stand => ({
  kind: 'artemis.queue',
  waiting: 100,
  consumers: 2,
  paused: false,
  verdict: 'HEALTHY',
  arriving: 1,
  leaving: 1,
  net: 0,
  drainEtaSeconds: null,
  ...over,
});

const cluster = (over: Partial<TroubledCluster> = {}): TroubledCluster => ({
  ...well,
  id: 'c1',
  silentNodes: [],
  notes: [],
  subscriptions: [],
  ...over,
});

const node = (over: Partial<SilentNode> = {}): SilentNode => ({
  id: 'n2',
  name: 'b2',
  state: 'NO_ANSWER',
  since: '2026-12-18T14:00:00Z',
  sinceKind: 'EXACT',
  reason: null,
  peers: [],
  role: null,
  ...over,
});

const NOW = '2026-12-18T14:07:20Z';
beforeEach(() => void vi.useFakeTimers({ now: Date.parse(NOW) }));
afterEach(() => void vi.useRealTimers());

describe('what an alert fires on', () => {
  it.each([
    ['subscription:orders', { subscription: 'orders' }],
    ['node:n7', { node: 'n7' }],
    ['node:n7/subscription:a/b', { node: 'n7', subscription: 'a/b' }],
    ['cluster', {}],
    ['rahdar', {}],
    ['flow:checkout', { other: 'checkout' }],
  ])('is read from %s', (subjectKey, subject) => {
    expect(subjectOf({ subjectKey })).toEqual(subject);
  });

  it('is a subscription by its name, or by its whole path in a virtual host', () => {
    const on = { subjectKey: 'subscription:shop/orders' };
    expect(firesOn(on, 'orders', 'rabbitmq.quorum-queue/shop/orders')).toBe(true);
    expect(firesOn(on, 'orders', 'rabbitmq.quorum-queue/%2F/orders')).toBe(false);
  });
});

describe('how a subscription stands', () => {
  it.each<[Partial<Stand>, string]>([
    [{ net: null }, 'Unknown'],
    [{ waiting: null }, 'Steady'],
    [{ net: 0.01 }, 'Steady'],
    [{ net: 143.4 }, 'Growing 143/s'],
    [{ net: -3 }, 'Falling 3/s'],
    [{ net: -3, drainEtaSeconds: 3_300 }, 'Clears in 55 min'],
    [{ verdict: 'STALLED', net: 0 }, 'Stalled'],
    [{ consumers: 0, kind: 'kafka.group-topic' }, 'No members'],
    [{ waiting: 0, consumers: 0 }, 'Empty'],
    // A log keeps its records: a group with no lag has read them, and the topic is not empty.
    [{ waiting: 0, consumers: 0, kind: 'kafka.group-topic' }, 'Caught up'],
    // It committed nothing on some partition, so what waits there is not known.
    [{ waiting: 0, kind: 'kafka.group-topic', verdict: 'INSUFFICIENT_DATA' }, 'Unknown'],
    [{ paused: true }, 'Paused'],
    [{ consumers: 0, verdict: 'NO_CONSUMERS' }, 'No consumers'],
    [{ consumers: 0, verdict: 'DEAD_LETTERS_ARRIVING', holds: 'DEAD_LETTERS' }, 'New dead letters'],
    [{ consumers: 0, verdict: 'NO_CONSUMERS_EXPECTED', holds: 'DEAD_LETTERS' }, 'Dead letters'],
    [{ consumers: 0, verdict: 'NO_CONSUMERS_EXPECTED', holds: 'EXPIRED' }, 'Expired'],
    // An operator marked it.
    [{ consumers: 0, verdict: 'NO_CONSUMERS_EXPECTED' }, 'None expected'],
    // Whether they arrive is not measured yet, and what it holds is known.
    [{ consumers: 0, verdict: 'INSUFFICIENT_DATA', holds: 'DEAD_LETTERS' }, 'Dead letters'],
    // More waits than may.
    [{ consumers: 0, verdict: 'NO_CONSUMERS', holds: 'DEAD_LETTERS' }, 'No consumers'],
    [{ consumers: 0, waiting: 0, verdict: 'NO_CONSUMERS_EXPECTED', holds: 'DEAD_LETTERS' }, 'Empty'],
  ])('%j is said as %s', (over, words) => {
    expect(clockOf(stand(over)).words).toBe(words);
  });
});

describe('what needs the operator', () => {
  const sentences = (c: TroubledCluster, alerts: FiringAlert[] = []) => troubleOf([c], alerts).map(sentenceOf);

  it.each<[Partial<SilentNode>, string]>([
    [{}, 'b2 has not answered for 7 min'],
    [{ sinceKind: 'FIRST_SEEN' }, 'b2 has not answered for at least 7 min'],
    [{ state: 'NEVER_ANSWERED', since: null, sinceKind: null }, 'b2 has not answered yet'],
    [{ state: 'REFUSED' }, 'b2 has refused the account for 7 min'],
  ])('is a silent node %j, said as "%s"', (over, words) => {
    expect(sentences(cluster({ silentNodes: [node(over)] }))).toEqual([words]);
  });

  it('gives why a node is silent, from the server’s sentence on it', () => {
    const [t] = troubleOf(
      [cluster({ silentNodes: [node()], notes: ['Node b2 did not answer: connection refused'] })],
      [],
    );
    expect(t.place).toBe('connection refused');
  });

  it('keeps a sentence about a silent node that says something else', () => {
    const notes = ['Node b2 has a network partition: a1'];
    expect(sentences(cluster({ level: 'CRITICAL', silentNodes: [node()], notes }))).toEqual([
      'payments: node b2 has a network partition: a1',
      'b2 has not answered for 7 min',
    ]);
  });

  it('is a cluster nobody reaches as one thing, not one for each of its nodes', () => {
    expect(
      sentences(
        cluster({
          reachability: 'UNREACHABLE',
          since: '2026-12-18T14:00:00Z',
          silentNodes: [node(), node({ id: 'n1' })],
        }),
      ),
    ).toEqual(['payments has not answered for at least 7 min']);
  });

  it('is a subscription whose backlog is unknown when an alert fires on it, and says it is unknown', () => {
    const subscriptions = [
      { id: 'artemis.queue/orders', name: 'orders', estimate: false, stand: stand({ waiting: null }) },
    ];
    expect(sentences(cluster({ subscriptions }), [alert({})])).toEqual([
      'orders: backlog growing, its backlog is unknown',
    ]);
    expect(sentences(cluster({ subscriptions }))).toEqual([]);
  });

  it('is led by a critical cluster, then a node nobody stands in for, then a standby, wherever they are', () => {
    const split = cluster({
      id: 'c2',
      name: 'edge',
      level: 'CRITICAL',
      notes: ['Two nodes of a pair serve.', 'Slow.'],
    });
    const standby = node({ id: 'n3', name: 'a2', peers: [{ name: 'a1', serving: true }], role: 'BACKUP' });
    const all = troubleOf([cluster({ silentNodes: [standby, node()] }), split], []);
    expect(all.map(sentenceOf)).toEqual([
      'edge: two nodes of a pair serve',
      'b2 has not answered for 7 min',
      'a2 has not answered for 7 min',
      'edge: slow',
    ]);
    expect(causeOf([...all].reverse())?.name).toBe('edge');
  });

  it('never calls a primary that failed over a standby', () => {
    const peers = [{ name: 'edge-backup', serving: true }];
    expect(placeOf(node({ peers, role: 'PRIMARY' }))).toBe('edge-backup serves');
    expect(placeOf(node({ peers, role: null }))).toBe('edge-backup serves');
    expect(placeOf(node({ peers, role: 'BACKUP' }))).toBe('standby of edge-backup');
    expect(placeOf(node({ peers: [{ name: 'b1', serving: false }], role: 'PRIMARY' }))).toBe(
      'no node of its pair serves',
    );
  });

  it('keeps what a subscription reads apart from the rule that fires on it', () => {
    const subscriptions = [
      {
        id: 'kafka.group-topic/analytics/Page.Views',
        name: 'analytics',
        destination: 'Page.Views',
        estimate: true,
        stand: stand(),
      },
    ];
    const [t] = troubleOf(
      [cluster({ subscriptions })],
      [alert({ subjectKey: 'subscription:analytics', ruleName: 'Lag above limit' })],
    );
    expect(t).toMatchObject({ on: 'Page.Views', fact: 'Lag above limit' });
    expect(stateOf(t)).toBe('Lag above limit');
    expect(sentenceOf(t)).toBe('analytics: lag above limit, ≈\u00a0100 waiting');
  });

  const deadLetters = (over: Partial<Stand> = {}) => ({
    id: 'q/DLQ',
    name: 'DLQ',
    estimate: false,
    stand: stand({
      consumers: 0,
      waiting: 4_210,
      net: 9,
      verdict: 'DEAD_LETTERS_ARRIVING',
      holds: 'DEAD_LETTERS',
      newDeadLetters: 12,
      ...over,
    }),
  });

  it('is new dead letters, after work that nobody takes, and never the page’s lead beside it', () => {
    const orders = {
      id: 'q/orders',
      name: 'orders',
      estimate: false,
      stand: stand({ waiting: 300, consumers: 0, verdict: 'NO_CONSUMERS', net: 0 }),
    };
    const both = troubleOf([cluster({ subscriptions: [deadLetters(), orders] })], []);
    expect(both.map(sentenceOf)).toEqual([
      'orders has no consumers, 300 waiting',
      'DLQ: 12 new dead letters, 4,210 waiting',
    ]);
    expect(leadOf(both)?.name).toBe('orders');
    const [alone] = troubleOf([cluster({ subscriptions: [deadLetters({ newDeadLetters: 1 })] })], []);
    expect(alone.tone).toBe('warning');
    expect(sentenceOf(alone)).toBe('DLQ: 1 new dead letter, 4,210 waiting');
    expect(steadyOf(alone)).toBe('DLQ has new dead letters');
    expect(leadOf([alone])).toBe(alone);
    const floor = cluster({ subscriptions: [deadLetters({ newDeadLettersAtLeast: true })] });
    expect(sentences(floor)).toEqual(['DLQ: at least 12 new dead letters, 4,210 waiting']);
  });

  it('is not a dead-letter or expiry queue at rest, unless an alert fires on it', () => {
    const resting = { verdict: 'NO_CONSUMERS_EXPECTED', newDeadLetters: 0 };
    const subscriptions = [deadLetters(resting), { ...deadLetters({ ...resting, holds: 'EXPIRED' }), id: 'q/e' }];
    expect(sentences(cluster({ subscriptions }))).toEqual([]);
    const rule = alert({ subjectKey: 'subscription:DLQ', ruleName: 'Backlog above 4,000' });
    expect(sentences(cluster({ subscriptions: [deadLetters(resting)] }), [rule])).toEqual([
      'DLQ: backlog above 4,000, 4,210 waiting',
    ]);
  });

  it('is said to a listener without the figures that move', () => {
    const [silent] = troubleOf([cluster({ silentNodes: [node()] })], []);
    expect(steadyOf(silent)).toBe('b2 does not answer');
    const subscriptions = [{ id: 'q/orders', name: 'orders', estimate: false, stand: stand({ net: 143 }) }];
    const [growing] = troubleOf([cluster({ subscriptions })], [alert({})]);
    expect(sentenceOf(growing)).toBe('orders is growing 143/s, 100 waiting');
    expect(steadyOf(growing)).toBe('orders is growing');
  });

  it('keeps the alerts of a cluster that has not been read yet', () => {
    expect(sentences(cluster({ reachability: 'NEVER_CONTACTED' }), [alert({ subjectKey: 'cluster' })])).toEqual([
      'payments has not been read yet',
      'Backlog growing, on payments',
    ]);
  });

  it('names a finding of the setup review in words, with the node it is on, and never by its code', () => {
    const found = alert({ seq: 1, subjectKey: 'setup:CLUSTER_STRANDED_MESSAGES:node:n1', ruleName: 'Setup risk' });
    const [trouble] = troubleOf([cluster({ nodeNames: new Map([['n1', 'a1']]) })], [found]);
    expect(trouble).toMatchObject({ name: 'Cluster stranded messages', on: 'a1', fact: 'Setup risk' });
    expect(trouble.silent).toBeUndefined();
  });

  it('names an alert on a node that answers, and one on a subscription no list holds', () => {
    const alerts = [
      alert({ seq: 1, subjectKey: 'node:n1', ruleName: 'Clock skew' }),
      alert({ seq: 2, subjectKey: 'subscription:gone' }),
      alert({ seq: 3, subjectKey: 'cluster', ruleName: 'Split brain', severity: 'CRITICAL' }),
    ];
    expect(sentences(cluster({ nodeNames: new Map([['n1', 'a1']]) }), alerts)).toEqual([
      'Split brain, on payments',
      'a1: clock skew',
      'gone: backlog growing',
    ]);
  });
});

describe('words and figures', () => {
  it.each([
    ['Backlog growing', 'backlog growing'],
    ['Split-brain', 'split-brain'],
    ['DLQ above 100', 'DLQ above 100'],
    ['Page.Views lag', 'Page.Views lag'],
    ['TLS handshake failed', 'TLS handshake failed'],
  ])('%s goes on after a name as %s', (words, after) => {
    expect(lowerFirst(words)).toBe(after);
  });

  it('ends a line of partial rates in a floor, and one that ended early in nothing', () => {
    expect(floorEnd([1, 2, null], true)).toBe('≥\u00a02');
    expect(floorEnd([1, null, null], true)).toBeUndefined();
    expect(floorEnd([1, 2], false)).toBeUndefined();
  });
});

describe('what happened', () => {
  const lines = (changes: Parameters<typeof happeningsOf>[0]['changes']) =>
    happeningsOf({ alerts: [], clusters: [], changes }).map((h) =>
      [h.subject, h.what, h.outcome].filter(Boolean).join(' '),
    );
  const change = { id: '1', at: NOW, to: '/audit' };

  it('says a change by what it was made to, whatever form its action was recorded in', () => {
    expect(lines([{ ...change, action: 'PAUSE_SUBSCRIPTION', subject: 'orders', outcome: 'SUCCESS' }])).toEqual([
      'orders paused',
    ]);
    expect(lines([{ ...change, action: 'message.transfer', subject: 'orders', outcome: 'REFUSED' }])).toEqual([
      'orders message transfer refused',
    ]);
    expect(lines([{ ...change, action: 'EXPORT_AUDIT', outcome: 'PENDING' }])).toEqual(['Export audit pending']);
    expect(lines([{ ...change, kind: 'event', words: 'Consumer closed' }])).toEqual(['Consumer closed']);
  });

  it('is one line for a silence and the alert it set off, at the time it began', () => {
    const happened = happeningsOf({
      changes: [],
      clusters: [{ id: 'c1', silentNodes: [node()] }],
      alerts: [alert({ subjectKey: 'node:n2', startedAt: '2026-12-18T14:00:40Z' })],
    });
    expect(happened).toHaveLength(1);
    expect(happened[0]).toMatchObject({ kind: 'outage', subject: 'b2', at: Date.parse('2026-12-18T14:00:00Z') });
  });
});
