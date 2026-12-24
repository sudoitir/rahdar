import { Fragment } from 'react';
import { Anchor, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { sentenceList, waitLabel } from '../../kernel/approvals/words.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { operationPath } from '../../ui/held.ts';
import type { Column } from '../../ui/table/index.ts';
import type { PendingChange, Places, Policy } from './api.ts';
import { HeldLately, type Activity } from './Overview.tsx';
import classes from './Policies.module.css';
import { differences, draftOf, sizeText, whatText, whereText, type Difference } from './policy.ts';

export const policyPath = (id: string) => `/admin/approvals/${encodeURIComponent(id)}`;

const changeWords = (change: PendingChange) =>
  change.type === 'approval-policy.delete' ? 'Deletion waits' : 'Change waits';

/** What qualifies a cell, on a line of its own under it. */
function Two({ first, second }: Readonly<{ first: string; second?: string }>) {
  return (
    <>
      {first}
      {second ? (
        <Text size="xs" c="dimmed">
          {second}
        </Text>
      ) : null}
    </>
  );
}

const both = (first: string, second?: string) => (second ? `${first}, ${second}` : first);
const sizeOf = (policy: Policy) => (policy.minCount > 0 ? sizeText(policy) : undefined);
const factorOf = (policy: Policy) => (policy.mfaRequired ? 'With a second factor' : undefined);

/** Names in a row, each on one line: a name such as us-east-kafka never breaks at its hyphens. */
function Names({ text }: Readonly<{ text: string }>) {
  return text.split(', ').map((name, i, all) => (
    <Fragment key={name}>
      <span className={classes.name}>{i < all.length - 1 ? `${name},` : name}</span>{' '}
    </Fragment>
  ));
}

/** The policies in force: what each holds, where, and how it is decided. What is usual, such as any size, is not said. */
export function policyColumns(
  places: Places,
  waiting: ReadonlyMap<string, PendingChange>,
  activity?: Activity,
): Column<Policy>[] {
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
      max: 36,
    },
    {
      id: 'what',
      header: 'Holds',
      accessor: (p) => both(whatText(p, 2), sizeOf(p)),
      cell: (p) => <Two first={whatText(p, 2)} second={sizeOf(p)} />,
      kind: 'text',
      priority: 'essential',
      wrap: true,
      max: 40,
    },
    {
      id: 'where',
      header: 'Where',
      accessor: (p) => whereText(p, places),
      cell: (p) => <Names text={whereText(p, places)} />,
      kind: 'text',
      priority: 'essential',
      wrap: true,
      max: 24,
    },
    {
      id: 'wait',
      header: 'Waits at most',
      accessor: (p) => both(waitLabel(p.ttlSeconds), factorOf(p)),
      cell: (p) => <Two first={waitLabel(p.ttlSeconds)} second={factorOf(p)} />,
      kind: 'text',
      priority: 'high',
      wrap: true,
      grow: false,
      max: 20,
    },
    ...(activity?.ready
      ? [
          {
            id: 'held',
            header: 'Held, 30 days',
            accessor: (p) => String(activity.byPolicy.get(p.id) ?? 0),
            cell: (p) => <HeldLately count={activity.byPolicy.get(p.id) ?? 0} total={activity.total} />,
            kind: 'text',
            priority: 'essential',
            grow: false,
            min: 16,
            max: 20,
          } satisfies Column<Policy>,
        ]
      : []),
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
