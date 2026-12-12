import { useCan } from '../../kernel/auth/useCan.ts';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';

/** Whether the caller holds a permission on the cluster, as the control that needs it states it. */
export function useWriteGate(clusterId: string, permission: string, label: string): GateVerdict {
  const { can, loading } = useCan();
  return permissionGate(can(permission, clusterId), label, { loading });
}

/** How many of a thing, with its noun in the right number. */
export function countOf(count: number, one: string, many = `${one}s`): string {
  return `${count.toLocaleString()} ${count === 1 ? one : many}`;
}
