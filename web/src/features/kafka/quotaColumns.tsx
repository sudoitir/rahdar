import { Button } from '@mantine/core';

import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import { capital, isByteRate, isDefault, limitWords } from './quotaWords.ts';
import { QUOTA_KEYS, type Quota } from './quotasApi.ts';

/**
 * A column whose width does not depend on what is in it, so a grid shows the same columns empty and full, and the Columns
 * control counts the same hidden ones in both.
 */
const fixed = (ch: number) => ({ min: ch, max: ch });

const WIDTH: Record<string, number> = {
  producer_byte_rate: 14,
  consumer_byte_rate: 14,
  request_percentage: 14,
  controller_mutation_rate: 20,
  connection_creation_rate: 22,
};

/** The unit a limit that is not a byte rate is counted in, as its header carries it. */
const PLAIN_UNIT: Record<string, string> = {
  request_percentage: '%',
  controller_mutation_rate: 'per s',
  connection_creation_rate: 'per s',
};

const plainCell = (value: number | undefined): string => (value === undefined ? 'Not set' : String(value));

/** What a quota applies to: a user, a client id, both, or an address. */
const appliesTo = (q: Quota): string => q.entity.map((p) => p.type.toLowerCase().replace('_', '-')).join(' and ');

/** The quota table's columns: who it is for, then one column per limit Kafka knows, then the change control. */
export function quotaColumns(
  gate: GateVerdict | null,
  onChange: (quota: Quota) => void,
  waiting: Readonly<Record<string, string>> = {},
): Column<Quota>[] {
  const limits: Column<Quota>[] = QUOTA_KEYS.map((k, i) => {
    return {
      id: k.key,
      header: k.label,
      // A rate carries its unit in each cell, in the words the review and the dialogs use; a count's unit is in its header.
      short: isByteRate(k.key) ? k.short : `${k.short} (${PLAIN_UNIT[k.key]})`,
      accessor: (q: Quota) => (isByteRate(k.key) ? limitWords(k.key, q.limits[k.key]) : plainCell(q.limits[k.key])),
      ...fixed(WIDTH[k.key] ?? 14),
      description: `In ${k.unit}.`,
      kind: 'code' as const,
      priority: i < 2 ? ('essential' as const) : ('low' as const),
    };
  });
  return [
    // Wide enough for "user app, client-id reporting": a name in a list is never cut.
    {
      id: 'entity',
      header: 'Applies to',
      accessor: (q) => capital(q.label),
      kind: 'identifier',
      priority: 'essential',
      ...fixed(32),
    },
    {
      id: 'kind',
      header: 'Kind',
      accessor: (q) => appliesTo(q),
      kind: 'status',
      priority: 'high',
      ...fixed(18),
    },
    {
      id: 'default',
      header: 'Reach',
      accessor: (q) => (isDefault(q.entity) ? 'Default' : 'One entity'),
      cell: (q) => <StatusBadge tone="neutral">{isDefault(q.entity) ? 'Default' : 'One entity'}</StatusBadge>,
      kind: 'status',
      badge: true,
      priority: 'high',
      ...fixed(14),
    },
    ...limits,
    ...(gate ? [changeColumn(gate, onChange, waiting)] : []),
  ];
}

function changeColumn(
  gate: GateVerdict,
  onChange: (quota: Quota) => void,
  waiting: Readonly<Record<string, string>>,
): Column<Quota> {
  return {
    id: 'change',
    header: 'Change',
    accessor: (q) => (waiting[q.label] ? 'Held' : 'Change'),
    cell: (q) =>
      waiting[q.label] ? (
        <StatusBadge tone="info">Held</StatusBadge>
      ) : (
        <PermissionGate verdict={gate} what={`changing the quota of ${capital(q.label)}`}>
          <Button
            size="compact-xs"
            variant="subtle"
            disabled={gate.kind === 'blocked'}
            aria-label={`Change the quota of ${capital(q.label)}`}
            onClick={() => onChange(q)}
          >
            Change
          </Button>
        </PermissionGate>
      ),
    kind: 'status',
    priority: 'essential',
    // "Change" and, on a row the reader may not change, its "Why?" beside it.
    ...fixed(gate.kind === 'blocked' ? 18 : 9),
  };
}
