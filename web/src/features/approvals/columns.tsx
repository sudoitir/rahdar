import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { waitLabel } from '../../kernel/approvals/words.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { operationPath } from '../../ui/held.ts';
import type { Column } from '../../ui/table/index.ts';
import type { PendingChange, Places, Policy } from './api.ts';
import { differences, draftOf, sizeText, whatText, whereText, type Difference } from './policy.ts';

export const policyPath = (id: string) => `/admin/approvals/${encodeURIComponent(id)}`;

const changeWords = (change: PendingChange) =>
  change.type === 'approval-policy.delete' ? 'Deletion waits' : 'Change waits';

/** The policies in force: what each holds, where, from what size, and how it is decided. */
export function policyColumns(places: Places, waiting: ReadonlyMap<string, PendingChange>): Column<Policy>[] {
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
      max: 40,
    },
    {
      id: 'what',
      header: 'Holds',
      accessor: (p) => whatText(p),
      kind: 'text',
      priority: 'essential',
      wrap: true,
      grow: true,
    },
    {
      id: 'where',
      header: 'Where',
      accessor: (p) => whereText(p, places),
      kind: 'text',
      priority: 'essential',
      wrap: true,
    },
    { id: 'size', header: 'Size', accessor: sizeText, kind: 'status', priority: 'high' },
    { id: 'wait', header: 'Waits at most', accessor: (p) => waitLabel(p.ttlSeconds), kind: 'status', priority: 'low' },
    {
      id: 'mfa',
      header: 'Second factor',
      accessor: (p) => (p.mfaRequired ? 'Required' : 'Not required'),
      kind: 'status',
      priority: 'low',
    },
    ...(waiting.size > 0
      ? [
          {
            id: 'waiting',
            header: 'Waiting',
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
  return (
    differences(draftOf(previous), draftOf(version), places)
      .map((row) => row.field)
      .join(', ') || 'Nothing'
  );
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
    { id: 'by', header: 'By', accessor: (r) => r.version.changedBy, kind: 'identifier', priority: 'high', max: 32 },
    { id: 'at', header: 'When', accessor: (r) => absoluteLabel(r.version.changedAt), kind: 'time', priority: 'high' },
  ];
}

export function differenceColumns(before: string, after: string): Column<Difference>[] {
  return [
    { id: 'field', header: 'Field', accessor: (r) => r.field, kind: 'text', priority: 'essential', max: 24 },
    { id: 'before', header: before, accessor: (r) => r.before, kind: 'text', priority: 'essential', wrap: true },
    { id: 'after', header: after, accessor: (r) => r.after, kind: 'text', priority: 'essential', wrap: true },
  ];
}
