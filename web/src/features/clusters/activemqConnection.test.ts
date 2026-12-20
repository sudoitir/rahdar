import { describe, expect, it } from 'vitest';

import {
  activeMqFieldPath,
  activeMqFieldsOf,
  activeMqProblems,
  activeMqUpdate,
  nodeRow,
  storeGroupsOf,
  topologyWords,
  type ActiveMqFields,
} from './activemqConnection.ts';
import type { ActiveMqConnectionDetail } from './api.ts';

const row = (name: string, sharesStoreWith = '') =>
  nodeRow({ name, openwireUrl: `tcp://${name}:61616`, jolokiaUrl: `http://${name}:8161/api/jolokia`, sharesStoreWith });

const fields = (...nodes: ReturnType<typeof row>[]): ActiveMqFields => ({
  nodes,
  username: '',
  password: '',
  tlsBundle: '',
  watchIntervalSeconds: '',
});

describe('the message stores of an ActiveMQ Classic connection', () => {
  it('turns "shares with" links into groups named by their first node', () => {
    const values = fields(row('a1'), row('b1'), row('a2', 'a1'), row('c1'));
    expect([...storeGroupsOf(values)]).toEqual([
      [0, 'a1'],
      [2, 'a1'],
    ]);
  });

  it('joins a chain of links into one group, whichever direction they point', () => {
    const values = fields(row('a', 'b'), row('b'), row('c', 'b'));
    expect(new Set(storeGroupsOf(values).values())).toEqual(new Set(['a']));
    expect(storeGroupsOf(values).size).toBe(3);
  });

  it('ignores a link to a name no node holds', () => {
    expect(storeGroupsOf(fields(row('a', 'gone'), row('b'))).size).toBe(0);
  });

  it.each([
    ['one node', fields(row('a')), 'Single broker'],
    ['two independent brokers', fields(row('a'), row('b')), 'Network of 2 brokers'],
    ['a pair', fields(row('a'), row('b', 'a')), 'Shared-store pair'],
    ['a group of three', fields(row('a'), row('b', 'a'), row('c', 'a')), 'Shared-store group of 3 nodes'],
    [
      'a network with one pair',
      fields(row('a'), row('b', 'a'), row('c')),
      'Network of 2 brokers, one with a shared-store standby',
    ],
    [
      'a network of two pairs and a lone node',
      fields(row('a'), row('b', 'a'), row('c'), row('d', 'c'), row('e')),
      'Network of 3 brokers, 2 with a shared-store standby',
    ],
  ])('names %s', (_, values, words) => {
    expect(topologyWords(values)).toBe(words);
  });

  it('sends the group on each node of a pair and none on a node with its own store', () => {
    const update = activeMqUpdate(fields(row('a'), row('b', 'a'), row('c')));
    expect(update.nodes?.map((n) => n.storeGroup)).toEqual(['a', 'a', undefined]);
  });

  it('reads a stored group back as links: the first node to the second, the others to the first', () => {
    const stored = {
      nodes: ['a', 'b', 'c', 'd'].map((name) => ({
        name,
        openwireUrl: `tcp://${name}:61616`,
        jolokiaUrl: `http://${name}:8161/api/jolokia`,
        storeGroup: name === 'd' ? null : 'a',
      })),
      username: null,
      secretStored: false,
      tlsBundle: null,
      watchIntervalSeconds: 10,
    } as unknown as ActiveMqConnectionDetail;
    expect(activeMqFieldsOf(stored).nodes.map((n) => n.sharesStoreWith)).toEqual(['b', 'a', 'a', '']);
  });

  it('names a stale link on its node and says what to do', () => {
    const problems = activeMqProblems(fields(row('a', 'gone'), row('b')));
    expect(problems['nodes.0.sharesStoreWith']).toBe(
      'gone is no longer in this list. Choose another node, or Its own store.',
    );
  });

  it("maps a refusal of a node's storeGroup onto its message store field", () => {
    expect(activeMqFieldPath('nodes[1].storeGroup')).toBe('nodes.1.sharesStoreWith');
  });
});
