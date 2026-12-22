import { useCan } from '../../kernel/auth/useCan.ts';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import type { GroupDetail } from './api.ts';

/** Whether a group's offsets may be reset: the grant first, then what the group itself says. */
export function useResetGate(clusterId: string, group: GroupDetail | undefined): GateVerdict {
  const { can, loading } = useCan();
  const permitted = permissionGate(can('subscription:seek', clusterId), 'Reset offsets', { loading });
  if (permitted.kind === 'blocked') return permitted;
  if (group?.readOnly) return { kind: 'blocked', reason: group.readOnly };
  return permitted;
}
