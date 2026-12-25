import { sentenceList, waitLabel } from '../../kernel/approvals/words.ts';
import { actionLabel } from './actions.ts';
import type { Draft, Places, Policy, Trait } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

/** Each kind of change, with examples of what the server counts as one. */
export const KINDS: readonly {
  value: Trait;
  label: string;
  about: string;
  /** What is left of it once the policy names environments or clusters; none when all of it is. */
  placed?: string;
}[] = [
  {
    value: 'DESTRUCTIVE',
    label: 'Destructive changes',
    about: 'Purging or deleting a queue or topic, moving messages, resetting offsets.',
  },
  {
    value: 'ACCESS_CONTROL',
    label: 'Access changes',
    about: 'Users, roles, teams, API keys, plugins, cluster connections and ACLs.',
    placed: 'Only cluster connections and ACLs: users, roles and plugins belong to no environment.',
  },
  {
    value: 'SETTINGS',
    label: 'Settings changes',
    about: 'Settings, alert rules, notification channels and broker configuration.',
    placed: 'Only alert rules and broker configuration: the rest belongs to no environment.',
  },
  {
    value: 'BULK',
    label: 'Bulk changes',
    about: 'Bulk runs, and closing many connections at once.',
  },
  {
    value: 'GATE_INTEGRITY',
    label: 'Changes to approvals',
    about: 'Always held once a policy exists. Choose it to ask for more.',
    placed: 'Always held, and nearly all of them belong to no environment.',
  },
];

const kindOf = (trait: Trait) => KINDS.find((kind) => kind.value === trait);

export const MAX_NAME = 100;
const MAX_ENTRIES = 50;
const MIN_WAIT = 60;
const MAX_WAIT = 30 * 86_400;
const MAX_GROWTH = 1000;

export const EMPTY: Draft = {
  name: '',
  types: [],
  traits: [],
  environmentIds: [],
  clusterIds: [],
  minCount: 0,
  ttlSeconds: 86_400,
  // A busy queue holds a little more by the time somebody approves; with 0 such a request would have to be made again.
  tolerancePct: 10,
  mfaRequired: false,
};

export const draftOf = (policy: Policy): Draft => ({
  name: policy.name,
  types: policy.types,
  traits: policy.traits,
  environmentIds: policy.environmentIds,
  clusterIds: policy.clusterIds,
  minCount: policy.minCount,
  ttlSeconds: policy.ttlSeconds,
  tolerancePct: policy.tolerancePct,
  mfaRequired: policy.mfaRequired,
});

const listed = (items: string[], most = 3) =>
  items.length > most ? `${sentenceList(items.slice(0, most))} and ${items.length - most} more` : sentenceList(items);

const kindsText = (traits: readonly Trait[]) => sentenceList(traits.map((trait) => kindOf(trait)?.label ?? trait));

/** What a policy covers: the actions it names, the kinds of change, or both, which a change then has to meet. */
export function whatText({ types, traits }: Pick<Draft, 'types' | 'traits'>, most?: number): string {
  if (types.length === 0) return kindsText(traits);
  const actions = listed(types.map(actionLabel), most);
  return traits.length === 0 ? actions : `${actions}: only ${kindsText(traits).toLowerCase()}`;
}

export function whereText(
  { environmentIds, clusterIds }: Pick<Draft, 'environmentIds' | 'clusterIds'>,
  places: Pick<Places, 'environmentName' | 'clusterName'>,
): string {
  const environments = environmentIds.map(places.environmentName).join(', ');
  const clusters = clusterIds.map(places.clusterName).join(', ');
  if (clusters && environments) return `${clusters}, while in ${environments}`;
  return clusters || environments || 'Everywhere';
}

export const sizeText = ({ minCount }: Pick<Draft, 'minCount'>) =>
  minCount > 0 ? `From ${formatNumber(minCount)} messages` : 'Any size';

/** Ready-made policies, to start from. The one about production names the environment that is called so. */
export interface Template {
  id: string;
  title: string;
  about: string;
  draft: Draft;
}

const isProduction = (name: string) => /\b(prod|production|live)\b/i.test(name) && !/\b(non|pre)\b/i.test(name);

const REMOVING = ['message.delete', 'message.move', 'subscription.purge', 'transfer.execute'];
const LARGE = 1000;

export function templates(places: Pick<Places, 'environments'>, types: readonly string[] | undefined): Template[] {
  const production = places.environments.find(({ name }) => isProduction(name));
  const removing = REMOVING.filter((type) => types?.includes(type) ?? true);
  return [
    {
      id: 'destructive',
      title: production ? `Everything destructive in ${production.name}` : 'Everything destructive',
      about: 'Purges, deletes, moves and offset resets.',
      draft: {
        ...EMPTY,
        traits: ['DESTRUCTIVE'],
        environmentIds: production ? [production.id] : [],
      },
    },
    {
      id: 'access',
      title: 'Access changes',
      about: 'Users, roles, teams, API keys, plugins and clusters.',
      draft: { ...EMPTY, traits: ['ACCESS_CONTROL'], tolerancePct: 0 },
    },
    {
      id: 'large',
      title: 'Large purges and moves',
      about: `From ${formatNumber(LARGE)} messages, on every cluster.`,
      draft: { ...EMPTY, name: 'Large purges and moves', types: removing, minCount: LARGE },
    },
  ];
}

/** A name that says what the policy covers, for as long as nobody has written one. */
export function suggestedName(draft: Draft, places: Places, taken: readonly string[]): string {
  const what = draft.types.length > 0 ? listed(draft.types.map(actionLabel), 1) : kindsText(draft.traits);
  if (!what) return '';
  const where = whereText(draft, places);
  const base = where === 'Everywhere' ? what : `${what} in ${where}`;
  return freeName(base, taken);
}

/** The name, or with a number after it when another policy has it already. */
export function freeName(wanted: string, taken: readonly string[]): string {
  const base = wanted.slice(0, MAX_NAME - 3).trim();
  const used = new Set(taken.map((name) => name.toLowerCase()));
  let name = base;
  let n = 1;
  while (used.has(name.toLowerCase())) {
    n += 1;
    name = `${base} ${n}`;
  }
  return name;
}

/** What is wrong with a draft, by the field it is about. The server checks the same again. */
export function problems(draft: Draft, taken: readonly string[]): Partial<Record<keyof Draft, string>> {
  const found: Partial<Record<keyof Draft, string>> = {};
  const name = draft.name.trim();
  if (!name) found.name = 'Give the policy a name. Approvers see it on each request.';
  else if (name.length > MAX_NAME) found.name = `Keep the name to ${MAX_NAME} characters.`;
  else if (taken.some((other) => other.toLowerCase() === name.toLowerCase())) {
    found.name = 'Another policy already has this name.';
  }
  for (const field of ['types', 'environmentIds', 'clusterIds'] as const) {
    if (draft[field].length > MAX_ENTRIES) found[field] = `Choose at most ${MAX_ENTRIES}.`;
  }
  if (!Number.isInteger(draft.minCount) || draft.minCount < 0) found.minCount = 'Enter 0 or more messages.';
  if (!Number.isInteger(draft.tolerancePct) || draft.tolerancePct < 0 || draft.tolerancePct > MAX_GROWTH) {
    found.tolerancePct = `Enter 0 to ${MAX_GROWTH} percent.`;
  }
  if (!Number.isInteger(draft.ttlSeconds) || draft.ttlSeconds < MIN_WAIT || draft.ttlSeconds > MAX_WAIT) {
    found.ttlSeconds = 'Enter a time from 1 minute to 30 days.';
  }
  return found;
}

/** What no policy about environments or clusters covers. */
export const NOT_PLACED = 'Does not cover roles, users and other changes of the whole installation.';

/** Why a policy covers less than it seems to, for whoever writes it. */
export function gaps(draft: Draft, places: Places): string[] {
  const found: string[] = [];
  const placed = draft.environmentIds.length > 0 || draft.clusterIds.length > 0;
  if (placed) {
    found.push(NOT_PLACED);
  }
  // A cluster the reader does not see could be in one of them.
  const seen = draft.clusterIds.every((id) => places.clusters.some((cluster) => cluster.id === id));
  if (draft.environmentIds.length > 0 && draft.clusterIds.length > 0 && !places.loading && seen) {
    const reached = places.clusters.some(
      (cluster) =>
        draft.clusterIds.includes(cluster.id) &&
        cluster.environmentId != null &&
        draft.environmentIds.includes(cluster.environmentId),
    );
    if (!reached) found.push('None of these clusters is in these environments, so this covers nothing now.');
  }
  return found;
}

export interface Difference {
  field: string;
  before: string;
  after: string;
}

/** The fields two versions of a policy differ in, in words. */
export function differences(before: Draft, after: Draft, places: Places): Difference[] {
  const all = (items: string[], none: string) => (items.length > 0 ? items.join(', ') : none);
  const rows: [string, (draft: Draft) => string][] = [
    ['Name', (d) => d.name],
    ['Kinds of change', (d) => (d.traits.length > 0 ? kindsText(d.traits) : 'Any')],
    ['Actions', (d) => (d.types.length > 0 ? sentenceList(d.types.map(actionLabel)) : 'Any')],
    ['Environments', (d) => all(d.environmentIds.map(places.environmentName), 'Any')],
    ['Clusters', (d) => all(d.clusterIds.map(places.clusterName), 'Any')],
    ['Size', sizeText],
    ['Waits at most', (d) => waitLabel(d.ttlSeconds)],
    ['May affect more than approved', (d) => `${d.tolerancePct}%`],
    ['Second factor', (d) => (d.mfaRequired ? 'Required' : 'Not required')],
  ];
  return rows
    .map(([field, text]) => ({ field, before: text(before), after: text(after) }))
    .filter((row) => row.before !== row.after);
}

/** Whether two drafts say the same, in whatever order they say it. */
export function sameDraft(a: Draft, b: Draft): boolean {
  const key = (draft: Draft) =>
    JSON.stringify([
      draft.name.trim(),
      ...[draft.types, draft.traits, draft.environmentIds, draft.clusterIds].map((list) =>
        [...list].sort((x, y) => x.localeCompare(y)),
      ),
      draft.minCount,
      draft.ttlSeconds,
      draft.tolerancePct,
      draft.mfaRequired,
    ]);
  return key(a) === key(b);
}
