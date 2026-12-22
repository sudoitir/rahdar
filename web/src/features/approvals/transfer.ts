import { formatNumber } from '../../ui/number.ts';
import type { ImportResult, PolicyFile } from './api.ts';

type ImportedPolicy = ImportResult['policies'][number];
type ImportedRoute = ImportResult['notificationRoutes'][number];

export const counted = (count: number, one: string, many: string) =>
  `${formatNumber(count)} ${count === 1 ? one : many}`;

export const policies = (count: number) => counted(count, 'policy', 'policies');

const isRecord = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null;

/** Reads a chosen file, or says what is wrong with it. What each policy in it says is for the server to check. */
export function readPolicyFile(text: string): PolicyFile | string {
  let read: unknown;
  try {
    read = JSON.parse(text);
  } catch {
    return 'It is not JSON. Choose a file that was exported from here, or written in its format.';
  }
  if (!isRecord(read) || read.format !== 'approval-policies' || !Array.isArray(read.policies)) {
    return 'It holds no approval policies. Choose a file that was exported from here, or written in its format.';
  }
  return read as unknown as PolicyFile;
}

/** The policies whose newest version in the file is their deletion. The server's answer does not say so. */
export function deletedIn(file: PolicyFile): ReadonlySet<string> {
  const newest = (versions: PolicyFile['policies'][number]['versions'] | undefined) =>
    versions?.reduce((a, b) => (b.version > a.version ? b : a), versions[0]);
  return new Set(file.policies.filter((policy) => newest(policy?.versions)?.deleted).map((policy) => policy.id));
}

/** What happens to one thing in the file: in a word or two, why or how far, and how much attention it needs. */
export interface Fate {
  word: string;
  more?: string;
  tone?: 'warning' | 'danger';
}

const versions = (count: number) => counted(count, 'version', 'versions');

export function policyFate(policy: ImportedPolicy, deleted: boolean): Fate {
  switch (policy.outcome) {
    case 'NEW':
      return deleted
        ? { word: 'Only its history', more: 'It was deleted, so it holds nothing.' }
        : { word: 'Added', more: policy.versionsAdded > 1 ? `With ${versions(policy.versionsAdded)}.` : undefined };
    case 'EXTENDED':
      return deleted
        ? { word: 'Deleted', more: 'The file has its deletion.', tone: 'danger' }
        : { word: 'Changed', more: `${versions(policy.versionsAdded)} added. Version ${policy.version} decides.` };
    case 'UNCHANGED':
      return { word: 'Already here' };
    case 'NEWER_HERE':
      return { word: 'Stays as it is', more: `Version ${policy.version} is here and newer.` };
    default:
      return { word: 'Cannot be taken', more: policy.reason ?? undefined, tone: 'warning' };
  }
}

const ROUTE_WORD: Readonly<Record<ImportedRoute['outcome'], string>> = {
  NEW: 'Told about requests',
  CHANGED: 'Told something else',
  UNCHANGED: 'Already here',
  REMOVED: 'No longer told',
  KEPT_HERE: 'Stays as it is',
  LEFT_OUT: 'Cannot be taken',
};

export const routeFate = (route: ImportedRoute): Fate => ({
  word: ROUTE_WORD[route.outcome],
  more: route.reason ?? undefined,
  tone: route.outcome === 'LEFT_OUT' || route.outcome === 'REMOVED' ? 'warning' : undefined,
});

const ORDER: readonly ImportedPolicy['outcome'][] = ['LEFT_OUT', 'EXTENDED', 'NEW', 'NEWER_HERE', 'UNCHANGED'];

/** What needs somebody first, then what changes, then what does not. */
export const byAttention = (list: readonly ImportedPolicy[], deleted: ReadonlySet<string>) =>
  [...list].sort(
    (a, b) =>
      ORDER.indexOf(a.outcome) - ORDER.indexOf(b.outcome) ||
      Number(deleted.has(b.id ?? '')) - Number(deleted.has(a.id ?? '')),
  );

/** What an import would do, added up. */
export interface Sum {
  /** Policies that are added or changed, without those that are deleted. */
  taken: number;
  deleted: number;
  leftOut: number;
  /** Whether anything at all would be different afterwards. */
  changes: boolean;
  routesChange: boolean;
}

export function sumOf(
  { policies: list, grants, notificationRoutes }: ImportResult,
  deletedOnes: ReadonlySet<string> = new Set(),
): Sum {
  const changed = list.filter(({ outcome }) => outcome === 'NEW' || outcome === 'EXTENDED');
  const deleted = changed.filter(({ id, outcome }) => outcome === 'EXTENDED' && deletedOnes.has(id ?? '')).length;
  const routesChange = notificationRoutes.some(({ outcome }) => ['NEW', 'CHANGED', 'REMOVED'].includes(outcome));
  return {
    taken: changed.length - deleted,
    deleted,
    leftOut: list.filter(({ outcome }) => outcome === 'LEFT_OUT').length,
    changes: changed.length > 0 || grants.length > 0 || routesChange,
    routesChange,
  };
}

/** What the import does to policies, for its button and for what is said once it is done. */
export function importText({ taken, deleted }: Sum): string {
  if (deleted === 0) return taken > 0 ? policies(taken) : '';
  return taken > 0 ? `${policies(taken)} and delete ${deleted}` : `and delete ${policies(deleted)}`;
}

/** The permissions the import needs besides managing policies, and what for, that whoever is signed in does not have. */
export function lacking(result: ImportResult, can: (permission: string) => boolean): string[] {
  const missing: string[] = [];
  if (result.grants.length > 0 && !can('user:admin'))
    missing.push('It changes what roles hold, which needs user:admin.');
  if (sumOf(result).routesChange && !can('alert:write')) {
    missing.push('It changes what channels are told, which needs alert:write.');
  }
  return missing;
}

export const exportName = (now: Date) => `approval-policies-${now.toISOString().slice(0, 10)}.json`;
