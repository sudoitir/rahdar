import type { ResourceRef } from '../../../kernel/api/resourceId.ts';
import type { DependencyThing, DependencyView } from './api.ts';

/**
 * What Flow names a resource by: its id without the kind, so a group on a topic (`billing/orders`) or a queue of a
 * virtual host is found by the whole path, and a resource with one segment by its name.
 */
export function flowName(target: ResourceRef): string {
  const path = target.id.slice(target.kind.length + 1);
  return path.includes('/') ? path : target.name;
}

/** A path as people read it: its segments are percent-encoded, a plain name is not. */
export function shownName(thing: Pick<DependencyThing, 'type' | 'name'>): string {
  if (thing.type === 'APPLICATION' && !thing.name) return 'Unnamed application';
  if (thing.type === 'APPLICATION' || thing.type === 'ELSEWHERE' || !thing.name.includes('/')) return thing.name;
  try {
    const segments = thing.name.split('/').map(decodeURIComponent);
    // RabbitMQ's default virtual host is named by a slash, which says nothing in front of every name.
    return (segments[0] === '/' ? segments.slice(1) : segments).join('/');
  } catch {
    return thing.name;
  }
}

export const TYPE_WORD: Record<DependencyThing['type'] | 'CLUSTER', string> = {
  APPLICATION: 'Application',
  DESTINATION: 'Destination',
  SUBSCRIPTION: 'Subscription',
  ELSEWHERE: 'Outside Rahdar',
  CLUSTER: 'Cluster',
};

/** What an application's name is, when it is not a client id of its own. */
export const NAMED_BY_WORD: Record<string, string> = {
  CLIENT_ID: 'client id',
  USER: 'user',
  HOST: 'host',
  NOTHING: 'unnamed',
};

/** The same thing in every answer, unlike its number, which belongs to one answer. */
export const keyOf = (t: DependencyThing) => [t.type, t.clusterId ?? '', t.namedBy ?? '', t.name].join(':');

const count = (n: number, one: string) => `${n} ${one}${n === 1 ? '' : 's'}`;

/** What was found besides the start, counted by what it is: "2 applications, 1 destination". Empty for nothing. */
export function foundWords(view: DependencyView): string {
  const found = view.things.filter((t) => !t.start);
  const of = (type: DependencyThing['type']) => found.filter((t) => t.type === type).length;
  return [
    [of('APPLICATION'), 'application'] as const,
    [of('DESTINATION'), 'destination'] as const,
    [of('SUBSCRIPTION'), 'subscription'] as const,
    [of('ELSEWHERE'), 'outside broker'] as const,
  ]
    .filter(([n]) => n > 0)
    .map(([n, one]) => count(n, one))
    .join(', ');
}

/** Why the answer may not be all of it, each in a sentence. */
export function doubts(view: DependencyView): string[] {
  const names = (list: DependencyView['clusters']) => list.map((c) => c.name).join(', ');
  const incomplete = view.clusters.filter((c) => c.incomplete);
  const silent = view.clusters.filter((c) => c.writersUnknown);
  return [
    ...(view.cut ? ['There is more than is shown. Start from something nearer to it.'] : []),
    ...(incomplete.length ? [`Not every connection was read on ${names(incomplete)}. Results may be missing.`] : []),
    ...(silent.length ? [`Applications that only write are not reported by ${names(silent)}.`] : []),
    ...(view.partial ? ['You may not read everything, so there may be more.'] : []),
  ];
}
