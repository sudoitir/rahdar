import { Button } from '@mantine/core';

import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import { isDefault, limitWords } from './quotaWords.ts';
import { QUOTA_KEYS, type Quota } from './quotasApi.ts';

/** What a quota applies to: a user, a client id, both, or an address. */
const appliesTo = (q: Quota): string => q.entity.map((p) => p.type.toLowerCase().replace('_', '-')).join(' and ');

/** The quota table's columns: who it is for, then one column per limit Kafka knows, then the change control. */
export function quotaColumns(gate: GateVerdict | null, onChange: (quota: Quota) => void): Column<Quota>[] {
  const limits: Column<Quota>[] = QUOTA_KEYS.map((k, i) => ({
    id: k.key,
    header: k.label,
    accessor: (q) => limitWords(k.key, q.limits[k.key]),
    kind: 'code',
    priority: i < 2 ? 'essential' : 'low',
  }));
  return [
    { id: 'entity', header: 'Applies to', accessor: (q) => q.label, kind: 'identifier', priority: 'essential' },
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
      cell: (q) => (
        <StatusBadge tone={isDefault(q.entity) ? 'info' : 'neutral'}>
          {isDefault(q.entity) ? 'Default' : 'One entity'}
        </StatusBadge>
      ),
      kind: 'status',
      badge: true,
      priority: 'high',
    },
    ...limits,
    ...(gate ? [changeColumn(gate, onChange)] : []),
  ];
}

function changeColumn(gate: GateVerdict, onChange: (quota: Quota) => void): Column<Quota> {
  return {
    id: 'change',
    header: 'Change',
    accessor: () => '',
    cell: (q) => (
      <PermissionGate verdict={gate} what={`changing the quota of ${q.label}`}>
        <Button
          size="compact-xs"
          variant="subtle"
          disabled={gate.kind === 'blocked'}
          aria-label={`Change the quota of ${q.label}`}
          onClick={() => onChange(q)}
        >
          Change
        </Button>
      </PermissionGate>
    ),
    kind: 'status',
    priority: 'essential',
  };
}
