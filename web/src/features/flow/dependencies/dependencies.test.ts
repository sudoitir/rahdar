import { describe, expect, it } from 'vitest';

import { runLayout } from '../../../ui/graph/elk.ts';
import { dependencyQuery } from './api.ts';
import { VIEW } from './fixtures.ts';
import { placesOf, throughOf, toElk, toReactFlow } from './layout.ts';
import { doubts, flowName, foundWords, keyOf, shownName } from './names.ts';
import { hasStart, validateDependencySearch } from './search.ts';

describe('the address of a dependency question', () => {
  it('keeps what it knows and drops the rest', () => {
    expect(validateDependencySearch({ type: 'QUEUE', name: 7, by: 'X', way: 'all', view: 'table' })).toEqual({
      name: '7',
      view: 'table',
    });
  });

  it('asks only when it names something to start from', () => {
    expect(hasStart({})).toBe(false);
    expect(hasStart({ type: 'DESTINATION', name: 'orders' })).toBe(false);
    expect(hasStart({ type: 'APPLICATION', name: 'shop', by: 'CLIENT_ID' })).toBe(true);
    expect(hasStart({ type: 'CLUSTER', cluster: 'c1' })).toBe(true);
  });

  it('asks about a whole cluster without a type', () => {
    expect(dependencyQuery({ type: 'CLUSTER', cluster: 'c1', way: 'needs' })).toBe('direction=BEFORE&clusterId=c1');
  });
});

describe('names', () => {
  it('names a resource as the server keeps it, and shows it as people write it', () => {
    const queue = { id: 'rabbitmq.queue/%2F/a%20b', kind: 'rabbitmq.queue', name: 'a b' };
    expect(flowName(queue)).toBe('%2F/a%20b');
    expect(shownName({ type: 'DESTINATION', name: '%2F/a%20b' })).toBe('a b');
    expect(shownName({ type: 'DESTINATION', name: 'pay%2Fments/a' })).toBe('pay/ments/a');
    expect(flowName({ id: 'kafka.topic/a%20b', kind: 'kafka.topic', name: 'a b' })).toBe('a b');
    expect(shownName({ type: 'APPLICATION', name: 'a%20b/c' })).toBe('a%20b/c');
  });

  it('counts what was found without the start', () => {
    expect(foundWords(VIEW)).toBe('1 application, 2 destinations, 1 subscription');
  });

  it('says each reason that something may be missing', () => {
    expect(doubts(VIEW)).toEqual([]);
    const [eu, us] = VIEW.clusters;
    const said = doubts({
      ...VIEW,
      cut: true,
      partial: true,
      clusters: [
        { ...eu, incomplete: true },
        { ...us, writersUnknown: true },
      ],
    });
    expect(said).toHaveLength(4);
    expect(said[1]).toContain('eu');
    expect(said[2]).toContain('us');
  });
});

describe('the diagram', () => {
  it('sends every link to the right, through the frames of the clusters', async () => {
    const places = placesOf(await runLayout(toElk(VIEW)));
    const { nodes, edges } = toReactFlow(VIEW, places, undefined, (t) => t.type);
    const byId = new Map(nodes.map((n) => [n.id, n]));
    const x = (id: string): number => {
      const node = byId.get(id)!;
      return node.position.x + (node.parentId ? x(node.parentId) : 0);
    };
    expect(edges).toHaveLength(4);
    for (const e of edges) expect(x(e.target), `${e.source} to ${e.target}`).toBeGreaterThan(x(e.source));
    expect(byId.get('t1')!.parentId).toBe('c:c1');
    expect(byId.get('t3')!.parentId).toBe('c:c2');
    expect(byId.get('t0')!.parentId).toBeUndefined();
  });

  it('keeps the ways through the open thing lit, and dims the rest', async () => {
    expect([...throughOf(VIEW, 2)].sort()).toEqual([0, 1, 2, 4]);
    const places = placesOf(await runLayout(toElk(VIEW)));
    const { nodes, edges } = toReactFlow(VIEW, places, keyOf(VIEW.things[2]), (t) => t.type);
    expect(nodes.filter((n) => n.data.dimmed).map((n) => n.id)).toEqual(['t3']);
    expect(edges.filter((e) => e.className === 'dimmed').map((e) => e.target)).toEqual(['t3']);
  });

  it('lays out a loop', async () => {
    const loop = { ...VIEW, links: [...VIEW.links, { from: 3, to: 1, via: 'SHOVEL' }] };
    expect(Object.keys(placesOf(await runLayout(toElk(loop))))).toHaveLength(7);
    expect(throughOf(loop, 1).size).toBe(5);
  });
});
