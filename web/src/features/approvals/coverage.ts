import { actionsNamed, type Row } from './actions.ts';
import type { Places, Policy } from './api.ts';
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

interface Spot {
  id: string;
  name: string;
  environmentId?: string;
  clusterIds: string[];
  /** Changes that act on no cluster, such as those of roles. */
  installation?: boolean;
}

/** How many of the actions the policy names belong in the row and are made there; null when it names none at all. */
function actionsHeld({ types, traits, clusterIds }: Policy, row: Row, spot: Spot): number | null {
  if (types.length === 0 || types.includes('*')) return null;
  const actions = types
    .flatMap((type) => actionsNamed(type, traits))
    .filter(
      ({ kinds, reach }) =>
        kinds.includes(row) &&
        (traits.length === 0 || (row !== 'OTHER' && kinds.some((kind) => kind !== 'OTHER' && traits.includes(kind)))) &&
        (reach === 'either' || (reach === 'installation') === (spot.installation ?? false)) &&
        // What is on no cluster yet is held by no policy that names some.
        (reach !== 'environment' || clusterIds.length === 0),
    );
  return new Set(actions.map(({ type }) => type)).size;
}

/**
 * A policy that names clusters is always limited to them, also when they are all there are: a cluster registered there,
 * and one the reader does not see, are not among them.
 */
function holder(policy: Policy, row: Row, spot: Spot, places: Places): Holder | null {
  const { traits, environmentIds, clusterIds, minCount } = policy;
  const actions = actionsHeld(policy, row, spot);
  if (actions === 0) return null;
  if (actions === null && traits.length > 0 && (row === 'OTHER' || !traits.includes(row))) return null;
  if (environmentIds.length > 0 && !environmentIds.includes(spot.environmentId ?? '')) return null;
  const here = clusterIds.filter((id) => spot.clusterIds.includes(id));
  if (clusterIds.length > 0 && here.length === 0) return null;
  const limits = [
    actions === null ? '' : actions === 1 ? '1 action' : `${actions} actions`,
    minCount > 0 ? sizeText(policy) : '',
    here.length > 0 ? `on ${here.map(places.clusterName).join(', ')}` : '',
  ].filter(Boolean);
  return {
    policy,
    limit: limits.length > 0 ? limits.join(', ').replace(', From', ', from') : undefined,
  };
}

function cell(policies: readonly Policy[], row: Row, spot: Spot, places: Places): Cell {
  const by = policies.flatMap((policy) => holder(policy, row, spot, places) ?? []);
  // What holds all of it is named first: a narrower policy may still ask for more.
  by.sort((a, b) => Number(a.limit !== undefined) - Number(b.limit !== undefined));
  if (by.length === 0) return { held: 'none', by };
  return { held: by[0].limit === undefined ? 'all' : 'part', by };
}

/** Whether a policy names an action of no kind, which then needs a row of its own. */
export const namesOther = (policies: readonly Policy[]) =>
  policies.some(
    ({ types, traits }) =>
      traits.length === 0 &&
      types.some((type) => type !== '*' && actionsNamed(type, traits).some(({ kinds }) => kinds.includes('OTHER'))),
  );

/** Whether a policy names a cluster or environment that is gone or that the reader does not see, so no cell has it. */
export function namesHidden(policies: readonly Policy[], { environments, clusters }: Places): boolean {
  const seen = new Set([...environments, ...clusters].map(({ id }) => id));
  return policies.some((policy) => [...policy.environmentIds, ...policy.clusterIds].some((id) => !seen.has(id)));
}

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
