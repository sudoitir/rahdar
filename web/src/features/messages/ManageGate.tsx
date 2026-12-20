import { cloneElement, useContext, type ReactElement } from 'react';

import { PermissionGate } from '../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { ManageNoticeContext } from './manageNotice.ts';

/**
 * A control that needs Manage dead letters. Allowed: the control. Blocked under a page notice: the control, disabled
 * by its owner, described by the notice. Blocked on its own (a part shown outside the page): the usual "Why?" beside it.
 */
export function ManageGate({
  verdict,
  what,
  children,
}: Readonly<{ verdict: GateVerdict; what: string; children: ReactElement<{ 'aria-describedby'?: string }> }>) {
  const notice = useContext(ManageNoticeContext);
  if (verdict.kind === 'allowed') return children;
  if (notice) return cloneElement(children, { 'aria-describedby': notice });
  return (
    <PermissionGate verdict={verdict} what={what}>
      {children}
    </PermissionGate>
  );
}
