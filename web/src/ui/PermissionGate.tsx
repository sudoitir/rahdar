import type { ReactNode } from 'react';
import { Button, Popover, Text } from '@mantine/core';

import type { GateVerdict } from './permissionGate.ts';
import classes from './PermissionGate.module.css';

/**
 * Wraps a control the operator may not use, keeping it visible and explaining itself in place (non-negotiable #5): a
 * missing permission is not hidden, unlike what the cluster cannot do. A silently missing button would teach the
 * operator that the product cannot do something, when the truth is that their role does not allow it.
 *
 * <p>The explanation is a popover on a separate, focusable "Why?" button beside the disabled control, not a `title` or
 * a hover tooltip, because a disabled control takes no focus and a keyboard user would otherwise have no way to reach
 * the reason at all. The two are siblings, never nested: a button inside a button is invalid markup.
 *
 * <p>`what` names the control being explained. A screen with several gated controls otherwise announces the same "Why
 * this is unavailable" for each of them, which tells a screen-reader user nothing about which one it belongs to.
 */
export function PermissionGate({
  verdict,
  what,
  children,
}: Readonly<{
  verdict: GateVerdict;
  /** "applying address setting orders.#"; defaults to "this". */
  what?: string;
  children: ReactNode;
}>) {
  if (verdict.kind === 'allowed') {
    return <>{children}</>;
  }
  return (
    <span className={classes.root}>
      {children}
      <Popover width="21.25rem" position="bottom-end" withArrow shadow="md">
        <Popover.Target>
          <Button variant="subtle" size="compact-xs" aria-label={`Why ${what ?? 'this'} is unavailable`}>
            Why?
          </Button>
        </Popover.Target>
        <Popover.Dropdown>
          <Text size="xs">{verdict.reason}</Text>
        </Popover.Dropdown>
      </Popover>
    </span>
  );
}
