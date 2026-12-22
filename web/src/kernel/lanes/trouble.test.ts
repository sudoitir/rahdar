import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { firesOn, subjectOf } from './alerts.ts';
import type { FiringAlert } from './api.ts';
import { happeningsOf } from './happenings.ts';
import { clockOf, type Stand } from './readings.ts';
import {
  sentenceOf,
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
    [{ paused: true }, 'Paused'],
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
      'b2 has not answered for 7 min',
      'payments: node b2 has a network partition: a1',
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
