import { Text } from '@mantine/core';

import type { Column } from '../../ui/table/index.ts';
import type { ImportResult } from './api.ts';
import classes from './Policies.module.css';
import { policyFate, routeFate, type Fate } from './transfer.ts';

/** What happens to a row, with why under it; the word is coloured only where somebody should look. */
function FateCell({ fate }: Readonly<{ fate: Fate }>) {
  return (
    <>
      <span className={classes.fate} data-tone={fate.tone}>
        {fate.word}
      </span>
      {fate.more ? (
        <Text size="xs" c="dimmed">
          {fate.more}
        </Text>
      ) : null}
    </>
  );
}

const fateText = ({ word, more }: Fate) => (more ? `${word}. ${more}` : word);

function fateColumn<T>(fateOf: (row: T) => Fate): Column<T> {
  return {
    id: 'fate',
    header: 'What happens',
    accessor: (row) => fateText(fateOf(row)),
    cell: (row) => <FateCell fate={fateOf(row)} />,
    kind: 'text',
    priority: 'essential',
    wrap: true,
    max: 64,
  };
}

export function importedColumns(deleted: ReadonlySet<string>): Column<ImportResult['policies'][number]>[] {
  return [
    {
      id: 'name',
      header: 'Policy',
      accessor: (policy) => policy.name ?? policy.id ?? 'Without a name',
      kind: 'text',
      priority: 'essential',
      wrap: true,
      max: 40,
    },
    fateColumn((policy) => policyFate(policy, deleted.has(policy.id ?? ''))),
  ];
}

export const grantColumns: Column<ImportResult['grants'][number]>[] = [
  { id: 'role', header: 'Role', accessor: (g) => g.role, kind: 'text', priority: 'essential', wrap: true, max: 40 },
  { id: 'gets', header: 'Gets', accessor: (g) => g.permission, kind: 'code', priority: 'essential', wrap: true },
  {
    id: 'holds',
    header: 'Because it has',
    accessor: (g) => g.heldPermission,
    kind: 'code',
    priority: 'high',
    wrap: true,
  },
  {
    id: 'users',
    header: 'Users',
    accessor: (g) => g.users,
    kind: 'number',
    priority: 'high',
    description: 'Users who are granted the role directly',
  },
];

export const routeColumns: Column<ImportResult['notificationRoutes'][number]>[] = [
  {
    id: 'channel',
    header: 'Channel',
    accessor: (route) => route.channel ?? `Unknown channel ${route.channelId?.slice(-6) ?? ''}`.trim(),
    kind: 'text',
    priority: 'essential',
    wrap: true,
    max: 40,
  },
  fateColumn(routeFate),
];
