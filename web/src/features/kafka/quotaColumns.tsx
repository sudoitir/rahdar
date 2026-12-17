import { Button } from '@mantine/core';

import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import { capital, columnUnit, inUnit, isByteRate, isDefault } from './quotaWords.ts';
import { QUOTA_KEYS, type Quota } from './quotasApi.ts';

/** The unit a limit that is not a byte rate is counted in, as its header carries it. */
const PLAIN_UNIT: Record<string, string> = {
  request_percentage: '%',
  controller_mutation_rate: 'per s',
  connection_creation_rate: 'per s',
};

const plainCell = (value: number | undefined): string => (value === undefined ? 'Not set' : String(value));

/** A byte rate in its column's unit, or that it is not set. */
const columnCell = (bytes: number | undefined, unit: string): string =>
  bytes === undefined ? 'Not set' : inUnit(bytes, unit);

/** What a quota applies to: a user, a client id, both, or an address. */
const appliesTo = (q: Quota): string => q.entity.map((p) => p.type.toLowerCase().replace('_', '-')).join(' and ');

/** The quota table's columns: who it is for, then one column per limit Kafka knows, then the change control. */
export function quotaColumns(
  gate: GateVerdict | null,
  onChange: (quota: Quota) => void,
  waiting: Readonly<Record<string, string>> = {},
  rows: readonly Quota[] = [],
): Column<Quota>[] {
  const limits: Column<Quota>[] = QUOTA_KEYS.map((k, i) => {
    // One unit for the whole column, so its numbers compare by eye.
    const unit = isByteRate(k.key) ? columnUnit(rows.map((q) => q.limits[k.key])) : null;
    return {
      id: k.key,
      header: k.label,
      // An empty grid names the unit its rates will read in, so the header does not change when rows arrive.
      short: `${k.short} (${isByteRate(k.key) ? (unit ?? 'MiB/s') : PLAIN_UNIT[k.key]})`,
      accessor: (q: Quota) => (unit ? columnCell(q.limits[k.key], unit) : plainCell(q.limits[k.key])),
      // Wide enough for its own header with the unit: "Producer (KiB/s)" is never cut, at 200% zoom too.
      min: 18,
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
      min: 32,
    },
    {
      id: 'kind',
      header: 'Kind',
      accessor: (q) => appliesTo(q),
      kind: 'status',
      priority: 'high',
    },
    {
      id: 'default',
      header: 'Reach',
      accessor: (q) => (isDefault(q.entity) ? 'Default' : 'One entity'),
      cell: (q) => <StatusBadge tone="neutral">{isDefault(q.entity) ? 'Default' : 'One entity'}</StatusBadge>,
      kind: 'status',
      badge: true,
      priority: 'high',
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
    min: gate.kind === 'blocked' ? 18 : 9,
  };
}
