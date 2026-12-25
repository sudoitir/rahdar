import { List, Text } from '@mantine/core';
import type { ReactNode } from 'react';

import { Notice } from '../../ui/Notice.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { absoluteLabel } from '../time/time.ts';
import type { Operation, OperationStep } from './api.ts';
import { OUTCOME, actionWords } from './words.ts';
import { formatNumber } from '../../ui/number.ts';

const COLUMNS: Column<OperationStep>[] = [
  {
    id: 'action',
    header: 'Step',
    accessor: (s) => actionWords(s.action),
    kind: 'text',
    priority: 'essential',
    max: 40,
  },
  { id: 'target', header: 'Target', accessor: (s) => s.targetName ?? '', kind: 'identifier', priority: 'high' },
  {
    id: 'outcome',
    header: 'Outcome',
    accessor: (s) => OUTCOME[s.outcome].word,
    cell: (s) => <StatusBadge tone={OUTCOME[s.outcome].tone}>{OUTCOME[s.outcome].word}</StatusBadge>,
    kind: 'status',
    priority: 'essential',
    badge: true,
  },
  {
    id: 'affected',
    header: 'Affected',
    accessor: (s) => (s.affected == null ? '' : formatNumber(s.affected)),
    kind: 'number',
    priority: 'high',
  },
  { id: 'error', header: 'Cause', accessor: (s) => s.error ?? '', kind: 'text', priority: 'high', wrap: true, max: 64 },
  { id: 'at', header: 'When', accessor: (s) => absoluteLabel(s.at), kind: 'time', priority: 'low' },
];

/** The server lists at most this many steps of one operation. */
const MOST_STEPS = 200;

/** What the reader is told of the steps they may not read: how many, and nothing else. */
function elsewhereWords(count: number, more: boolean): string {
  const some = `${formatNumber(count)}${more ? ' more' : ''}`;
  return count === 1 ? `${some} step is where you have no access.` : `${some} steps are where you have no access.`;
}

/** What an operation did, step by step, as the audit log has it. */
export function OperationSteps({ steps, elsewhere }: Readonly<{ steps: readonly OperationStep[]; elsewhere: number }>) {
  return (
    <>
      {steps.length > 0 ? (
        <DataTable
          variant="static"
          columnsMenu={false}
          label="Steps"
          columns={COLUMNS}
          data={[...steps]}
          rowKey={(s) => String(s.id)}
          height={{ maxRows: 12 }}
          empty={null}
        />
      ) : null}
      {steps.length >= MOST_STEPS ? (
        <Text size="sm" c="dimmed">
          The first {MOST_STEPS} steps. The audit log has the rest.
        </Text>
      ) : null}
      {elsewhere > 0 ? (
        <Text size="sm" c="dimmed">
          {elsewhereWords(elsewhere, steps.length > 0)}
        </Text>
      ) : null}
    </>
  );
}

/**
 * What follows from how it ended, when that is not simply "done". The header's badge names the state.
 *
 * An error of several lines says what happened in the first and one cause in each of the others.
 */
export function OperationOutcome({
  operation,
  action,
}: Readonly<{
  operation: Operation;
  /** The way to all that failed, for work that has a page of its own. */
  action?: ReactNode;
}>) {
  const [said = '', ...causes] = operation.error?.split('\n') ?? [];
  const cause = said ? `${said} ` : '';
  const each =
    causes.length > 0 ? (
      <List size="sm" mt="xs" aria-label="Causes">
        {causes.map((line) => (
          <List.Item key={line}>{line}</List.Item>
        ))}
      </List>
    ) : null;
  switch (operation.state) {
    case 'PARTIAL':
      return (
        <Notice tone="warning" title="Part of it was not done" action={action}>
          {cause}What was done stays done.
          {each}
        </Notice>
      );
    case 'FAILED':
      return (
        <Notice tone="danger" title="It did not complete" action={action}>
          {cause}Check the target before you try again.
          {each}
        </Notice>
      );
    case 'REFUSED':
      return (
        <Notice tone="danger" title="Nothing was changed">
          {operation.error ?? 'It was refused when it ran.'}
        </Notice>
      );
    case 'OUTCOME_UNKNOWN':
      return (
        <Notice tone="warning" title="Check the target">
          {cause}It may or may not have taken effect, and doing it again could do it twice.
        </Notice>
      );
    default:
      return null;
  }
}
