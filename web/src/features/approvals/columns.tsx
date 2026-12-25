import { Anchor, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { sentenceList, waitLabel } from '../../kernel/approvals/words.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { absoluteLabel, serverNow } from '../../kernel/time/time.ts';
import { operationPath } from '../../ui/held.ts';
import type { Column } from '../../ui/table/index.ts';
import type { Activity, PendingChange, Places, Policy } from './api.ts';
import { differences, draftOf, type Difference } from './policy.ts';
import { inPeriod } from './tried.ts';

export const policyPath = (id: string) => `/admin/approvals/${encodeURIComponent(id)}`;

const changeWords = (change: PendingChange) =>
  change.type === 'approval-policy.delete' ? 'Deletion waits' : 'Change waits';

/** The policies in force and how each is decided; what they hold, and where, is in the map above them. */
export function policyColumns(waiting: ReadonlyMap<string, PendingChange>, activity?: Activity): Column<Policy>[] {
  const held = new Map(activity?.policies.map((policy) => [policy.policyId, policy.held]));
  return [
    {
      id: 'name',
      header: 'Policy',
      accessor: (p) => p.name,
      cell: (p) => (
        <Anchor component={Link} to={policyPath(p.id)} size="sm">
          {p.name}
        </Anchor>
      ),
      kind: 'text',
      priority: 'essential',
      wrap: true,
      grow: true,
    },
    {
      id: 'wait',
      header: 'Waits at most',
      accessor: (p) => waitLabel(p.ttlSeconds),
      kind: 'text',
      priority: 'essential',
      grow: false,
      max: 16,
    },
    {
      id: 'factor',
      header: 'Second factor',
      accessor: (p) => (p.mfaRequired ? 'Required' : 'Not required'),
      kind: 'text',
      priority: 'high',
      grow: false,
      max: 16,
    },
    ...(activity
      ? [
          {
            id: 'held',
            header: `Held ${inPeriod(activity, serverNow())}`,
            accessor: (p) => held.get(p.id) ?? 0,
            kind: 'number',
            priority: 'essential',
          } satisfies Column<Policy>,
        ]
      : []),
    {
      id: 'changed',
      header: 'Last changed',
      accessor: (p) => absoluteLabel(p.changedAt),
      cell: (p) => (
        <Text size="sm" span>
          {p.changedBy},{' '}
          <Text size="sm" span c="dimmed">
            <Ago at={p.changedAt} now={serverNow()} />
          </Text>
        </Text>
      ),
      kind: 'text',
      priority: 'high',
      grow: false,
      max: 28,
    },
    ...(waiting.size > 0
      ? [
          {
            id: 'waiting',
            header: 'Pending',
            accessor: (p) => {
              const change = waiting.get(p.id);
              return change ? changeWords(change) : '';
            },
            cell: (p) => {
              const change = waiting.get(p.id);
              return change ? (
                <Anchor component={Link} to={operationPath(change.requestId)} size="sm">
                  {changeWords(change)}
                </Anchor>
              ) : null;
            },
            kind: 'status',
            priority: 'essential',
          } satisfies Column<Policy>,
        ]
      : []),
  ];
}

/** A version with the one before it; `undefined` when that one is not loaded, `null` when there is none. */
export interface VersionRow {
  version: Policy;
  previous: Policy | null | undefined;
}

function changedText({ version, previous }: VersionRow, places: Places): string {
  if (version.deleted) return 'Deleted';
  if (previous === null) return 'Created';
  if (previous === undefined) return 'Load older versions to see';
  return sentenceList(differences(draftOf(previous), draftOf(version), places).map((row) => row.field)) || 'Nothing';
}

/** A policy's history, with what each version changed. */
export function versionColumns(places: Places): Column<VersionRow>[] {
  return [
    { id: 'version', header: 'Version', accessor: (r) => r.version.version, kind: 'number', priority: 'essential' },
    {
      id: 'changed',
      header: 'What changed',
      accessor: (r) => changedText(r, places),
      kind: 'text',
      priority: 'essential',
      wrap: true,
      grow: true,
    },
    { id: 'by', header: 'By', accessor: (r) => r.version.changedBy, kind: 'identifier', priority: 'high', grow: false },
    { id: 'at', header: 'When', accessor: (r) => absoluteLabel(r.version.changedAt), kind: 'time', priority: 'high' },
  ];
}

export function differenceColumns(before: string, after: string): Column<Difference>[] {
  return [
    { id: 'field', header: 'Field', accessor: (r) => r.field, kind: 'text', priority: 'essential', grow: false },
    { id: 'before', header: before, accessor: (r) => r.before, kind: 'text', priority: 'essential', wrap: true },
    { id: 'after', header: after, accessor: (r) => r.after, kind: 'text', priority: 'essential', wrap: true },
  ];
}
