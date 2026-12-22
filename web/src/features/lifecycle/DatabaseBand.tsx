import { Box } from '@mantine/core';

import type { DatabaseView } from './api.ts';
import { FigureBand, type Figure } from '../../ui/overview/FigureBand.tsx';
import { bytes, untilLimit } from './words.ts';

/** How large the database is, how fast it grows and when it reaches the limit its owner set. */
export function DatabaseBand({ database, loading }: Readonly<{ database?: DatabaseView; loading: boolean }>) {
  // The height with a warning, so that one arriving with the data moves nothing below.
  return (
    <Box mih="7.5rem">
      <FigureBand label="Database" figures={figures(database)} loading={loading} />
    </Box>
  );
}

function figures(database: DatabaseView | undefined): Figure[] {
  const growth = database?.growthBytes;
  const used = database?.usedPercent;
  return [
    {
      key: 'size',
      label: 'Database size',
      value: database ? bytes(database.bytes) : null,
      state: database ? 'exact' : 'unavailable',
      reason: database ? null : 'It could not be read.',
      detail: used == null ? undefined : `${used}% of its limit`,
      tone: used == null || used < 80 ? undefined : used < 95 ? 'warn' : 'danger',
    },
    {
      key: 'growth',
      label: 'Growth in 7 days',
      value: growth == null ? null : `${growth >= 0 ? '+' : ''}${bytes(growth)}`,
      state: growth == null ? 'unavailable' : 'exact',
      reason: growth == null ? 'Known after a week of samples.' : null,
    },
    {
      key: 'limit',
      label: 'Size limit',
      value: database ? limitWords(database) : null,
      state: database ? 'exact' : 'unavailable',
      reason: database ? null : 'It could not be read.',
      detail: database ? untilLimit(database) : undefined,
    },
  ];
}

const limitWords = (database: DatabaseView) => (database.limitBytes == null ? 'None' : bytes(database.limitBytes));
