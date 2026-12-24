/**
 * DIRECTION DRAFT, not for merging: what the server will say itself, worked out here from the addresses there already
 * are, so that the pages can be judged on real data. Replaced by fields of the request, the gate's status and a policy.
 */
import { useQueries, useQuery } from '@tanstack/react-query';

import { requestAll } from '../api/paging.ts';
import { request } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';
import type { Operation } from '../operations/api.ts';
import { useCan } from '../auth/useCan.ts';
import { heldKeys, type HeldOperationDetail } from './api.ts';

type Schemas = components['schemas'];

export interface Approver {
  id: string;
  name: string;
  role: string;
}

/** Enabled people with a role for the whole installation that lets them decide. */
export function useApprovers(): Approver[] | undefined {
  const { can } = useCan();
  const enabled = can('user:admin');
  const users = useQuery({
    queryKey: ['draft', 'users'],
    queryFn: () => requestAll<Schemas['UserView']>('/users'),
    enabled,
  });
  const roles = useQuery({
    queryKey: ['draft', 'roles'],
    queryFn: () => requestAll<Schemas['RoleView']>('/roles'),
    enabled,
  });
  if (!users.data || !roles.data) return undefined;
  const deciding = new Map(
    roles.data
      .filter((r) => r.permissions.some((p) => p === '*' || p === 'approval:decide' || p === 'approval:*'))
      .map((r) => [r.id, r.name]),
  );
  return users.data.flatMap((u) => {
    if (u.disabled) return [];
    const grant = u.grants.find((g) => g.scopeType === 'GLOBAL' && deciding.has(g.roleId));
    return grant ? [{ id: u.id, name: u.username, role: grant.roleName }] : [];
  });
}

export function useEnvironmentNames(): (text: string) => string {
  const { can } = useCan();
  const places = useQuery({
    queryKey: ['environments'],
    queryFn: () => requestAll<Schemas['EnvironmentView']>('/environments'),
    enabled: can('environment:read'),
  });
  return (text) => (places.data ?? []).reduce((words, place) => words.replaceAll(place.id, place.name), text);
}

const DAYS = 30 * 86_400_000;

/** How many changes there were lately, how many were held, and by which policy. */
export function useActivity() {
  const recent = useQuery({
    queryKey: ['draft', 'activity'],
    queryFn: () => request<{ data: Operation[] }>('/operations?scope=ALL&limit=100').then((p) => p.data),
  });
  const rows = (recent.data ?? []).filter((o) => Date.now() - Date.parse(o.askedAt) < DAYS);
  const held = rows.filter((o) => o.held);
  const details = useQueries({
    queries: held.map((o) => ({
      queryKey: heldKeys.detail(o.id),
      queryFn: () => request<HeldOperationDetail>(`/held-operations/${o.id}`),
    })),
  });
  const byPolicy = new Map<string, number>();
  for (const { data } of details) {
    for (const p of data?.policyRule?.policies ?? []) byPolicy.set(p.id, (byPolicy.get(p.id) ?? 0) + 1);
  }
  return {
    ready: recent.isSuccess && details.every((d) => d.isSuccess),
    total: rows.length,
    held: held.length,
    byPolicy,
  };
}

const plain: Record<string, string> = {
  DESTRUCTIVE: 'Destructive changes',
  ACCESS_CONTROL: 'Access changes',
  SETTINGS: 'Settings changes',
  BULK: 'Bulk changes',
  GATE_INTEGRITY: 'Changes to approvals',
};
const actions: Record<string, string> = {
  'message.delete': 'Delete messages',
  'message.move': 'Move messages',
  'subscription.purge': 'Purge queues',
  'transfer.execute': 'Move messages between clusters',
};

export interface Fact {
  term: string;
  now?: string;
  after: string;
}

/** The rows and the sentence the server will write for a change of a policy. */
export function policyWords(
  detail: HeldOperationDetail,
  named: (text: string) => string,
): { sentence: string; facts: Fact[] } | null {
  if (detail.operation.type !== 'approval-policy.create') return null;
  const row = (label: string) => named(detail.display.find((r) => r.label === label)?.to ?? '');
  const list = (text: string, words: Record<string, string>) => {
    const all = text.split(', ').map((w) => words[w] ?? w);
    return all.map((w, i) => (i === 0 ? w : w.charAt(0).toLowerCase() + w.slice(1))).join(', ');
  };
  const traits = row('Operation traits');
  const types = row('Operation types');
  const what = traits !== 'any' ? list(traits, plain) : list(types, actions);
  const environments = row('Environments');
  const where = environments === 'any' ? 'Everywhere' : environments;
  const least = Number(row('Messages or records, at least'));
  const size = least > 0 ? `From ${least.toLocaleString('en')} messages` : undefined;
  const wait = row('Expires after');
  return {
    sentence: `${what}${where === 'Everywhere' ? ', on every cluster,' : ` in ${where}`}${size ? ` from ${least.toLocaleString('en')} messages` : ''} will wait for a second person.`,
    facts: [
      { term: 'Holds', after: what },
      { term: 'Where', after: where },
      ...(size ? [{ term: 'Size', after: size }] : []),
      { term: 'Waits at most', after: wait },
      { term: 'May grow by', after: row('Tolerance').replace(' %', '%') },
      {
        term: 'Approver signs in with',
        after: row('Second factor') === 'required' ? 'A second factor' : 'Any way they use',
      },
    ],
  };
}
