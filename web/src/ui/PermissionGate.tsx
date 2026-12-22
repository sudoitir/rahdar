import { useId, type ReactNode } from 'react';
import { Anchor, Button, Popover, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import type { GateVerdict } from './permissionGate.ts';
import classes from './PermissionGate.module.css';

/**
 * Wraps a control the operator may not use, keeping it visible and explaining itself in place (non-negotiable #5): a
 * missing permission is not hidden, and neither is what the broker refuses the connection's account, unlike what the
 * cluster cannot do. A silently missing button would teach the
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
  const reasonId = useId();
  if (verdict.kind === 'allowed') {
    return <>{children}</>;
  }
  return (
    <span className={classes.root}>
      {children}
      {/* A link in the explanation takes focus when it opens: the dropdown is not next in the tab order. */}
      <Popover
        width="21.25rem"
        position="bottom-end"
        withArrow
        shadow="md"
        trapFocus={verdict.link !== undefined}
        returnFocus
      >
        <Popover.Target>
          <Button variant="subtle" size="compact-xs" aria-label={`Why ${what ?? 'this'} is unavailable`}>
            Why?
          </Button>
        </Popover.Target>
        {/* Focus goes past the reason to the link, so the dialog's description is what says it. */}
        <Popover.Dropdown aria-describedby={reasonId}>
          <Text id={reasonId} size="xs">
            {verdict.reason}
          </Text>
          {verdict.link ? (
            <Anchor component={Link} to={verdict.link.to} size="xs">
              {verdict.link.label}
            </Anchor>
          ) : null}
        </Popover.Dropdown>
      </Popover>
    </span>
  );
}
