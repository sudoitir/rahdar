import { actionsNamed } from './actions.ts';
import type { Places, Policy, Trait } from './api.ts';
import { sizeText } from './policy.ts';

export type Held = 'all' | 'part' | 'none';

/** One policy's part in a cell; `limit` is what keeps it from holding everything there. */
export interface Holder {
  policy: Policy;
  limit?: string;
}

export interface Cell {
  held: Held;
  by: Holder[];
}

/** Places that every policy treats alike, so they are read as one. */
export interface Place {
  id: string;
  name: string;
  hint?: string;
  cells: Record<string, Cell>;
}

/** What a row is about: a kind of change, or the actions policies name that are of none. */
export type Row = Trait | 'OTHER';

interface Spot {
  id: string;
  name: string;
  environmentId?: string;
  clusterIds: string[];
  /** Changes that act on no cluster, such as those of roles. */
  installation?: boolean;
}

interface Part extends Holder {
  /** Everything there that the row is about, on the clusters it holds it on. */
  whole: boolean;
  clusterIds: readonly string[];
}

/** How many of the actions the policy names belong in the row and are made there; null when it names none at all. */
function actionsHeld({ types, traits }: Policy, row: Row, spot: Spot): number | null {
  if (types.length === 0 || types.includes('*')) return null;
  const actions = types
    .flatMap(actionsNamed)
    .filter(
      ({ kinds, reach }) =>
        (row === 'OTHER' ? kinds.length === 0 : kinds.includes(row)) &&
        (traits.length === 0 || kinds.some((kind) => traits.includes(kind))) &&
        (reach === 'either' || (reach === 'installation') === (spot.installation ?? false)),
    );
  return new Set(actions.map(({ type }) => type)).size;
}

function holder(policy: Policy, row: Row, spot: Spot, places: Places): Part | null {
  const { traits, environmentIds, clusterIds, minCount } = policy;
  const actions = actionsHeld(policy, row, spot);
  if (actions === 0) return null;
  if (actions === null && traits.length > 0 && (row === 'OTHER' || !traits.includes(row))) return null;
  if (environmentIds.length > 0 && !environmentIds.includes(spot.environmentId ?? '')) return null;
  const here = clusterIds.length === 0 ? spot.clusterIds : clusterIds.filter((id) => spot.clusterIds.includes(id));
  if (clusterIds.length > 0 && here.length === 0) return null;
  const limits = [
    actions === null ? '' : actions === 1 ? '1 action' : `${actions} actions`,
    minCount > 0 ? sizeText(policy) : '',
    here.length < spot.clusterIds.length ? `on ${here.map(places.clusterName).join(', ')}` : '',
  ].filter(Boolean);
  return {
    policy,
    limit: limits.length > 0 ? limits.join(', ').replace(', From', ', from') : undefined,
    whole: actions === null && minCount === 0,
    clusterIds: here,
  };
}

function cell(policies: readonly Policy[], row: Row, spot: Spot, places: Places): Cell {
  const parts = policies.flatMap((policy) => holder(policy, row, spot, places) ?? []);
  // What holds all of it is named first: a narrower policy may still ask for more.
  parts.sort((a, b) => Number(a.limit !== undefined) - Number(b.limit !== undefined));
  const by = parts.map(({ policy, limit }) => ({ policy, limit }));
  if (by.length === 0) return { held: 'none', by };
  const wholly = new Set(parts.flatMap((part) => (part.whole ? part.clusterIds : [])));
  const all = parts[0].limit === undefined || spot.clusterIds.every((id) => wholly.has(id));
  return { held: all && (parts[0].limit === undefined || wholly.size > 0) ? 'all' : 'part', by };
}

/** Whether a policy names an action of no kind, which then needs a row of its own. */
export const namesOther = (policies: readonly Policy[]) =>
  policies.some(({ types }) =>
    types.some((type) => type !== '*' && actionsNamed(type).some((a) => a.kinds.length === 0)),
  );

/** What waits for a second person, by kind of change, in each place: those the policies treat alike are one column. */
export function coverage(policies: readonly Policy[], places: Places, kinds: readonly Row[]): Place[] {
  const homeless = places.clusters.filter(({ environmentId }) => environmentId == null);
  const spots: Spot[] = [
    ...places.environments.map(({ id, name }) => ({
      id,
      name,
      environmentId: id,
      clusterIds: places.clusters.filter((cluster) => cluster.environmentId === id).map((cluster) => cluster.id),
    })),
    ...(homeless.length > 0
      ? [{ id: 'none', name: 'No environment', clusterIds: homeless.map((cluster) => cluster.id) }]
      : []),
  ];
  const alike = new Map<string, { spots: Spot[]; cells: Record<string, Cell> }>();
  for (const spot of spots) {
    const cells = Object.fromEntries(kinds.map((kind) => [kind, cell(policies, kind, spot, places)]));
    const key = kinds.map((kind) => keyOf(cells[kind])).join();
    const group = alike.get(key);
    if (group) group.spots.push(spot);
    else alike.set(key, { spots: [spot], cells });
  }
  const columns = [...alike.values()].map(({ spots: group, cells }) => ({
    id: group[0].id,
    name: group.length <= 3 ? group.map(({ name }) => name).join(', ') : `${group.length} environments`,
    cells,
  }));
  const own: Spot = { id: 'installation', name: 'Whole installation', clusterIds: [], installation: true };
  return [
    ...columns,
    {
      id: own.id,
      name: own.name,
      cells: Object.fromEntries(kinds.map((kind) => [kind, cell(policies, kind, own, places)])),
    },
  ];
}

/** Whether two cells say the same, so that neighbours can be one. */
export const sameCell = (a: Cell, b: Cell) => keyOf(a) === keyOf(b);

const keyOf = ({ held, by }: Cell) => JSON.stringify([held, by.map(({ policy, limit }) => [policy.id, limit])]);
