import { useMemo, useRef, type ReactNode } from 'react';
import { Button, Menu } from '@mantine/core';
import { IconChevronDown } from '@tabler/icons-react';

import { HostContext, useActionHost } from '../../kernel/actions/hostContext.ts';
import type { ActionHost } from '../../kernel/actions/types.ts';
import { ICON } from '../../ui/icons.ts';
import classes from './Records.module.css';

/** What can be done to the subscription, or to what is picked of it: a row's menu, for the whole list. */
export function ActionsMenu({ children }: Readonly<{ children: ReactNode }>) {
  const button = useRef<HTMLButtonElement>(null);
  const base = useActionHost();
  // A dialog an item opens hands the focus back to the button the menu hangs from.
  const host = useMemo<ActionHost>(() => {
    const back = () => button.current?.focus();
    return {
      ...base,
      open: (Dialog, props, options) => base.open(Dialog, props, { restoreFocus: options?.restoreFocus ?? back }),
      explain: (verdict, what, options) => base.explain(verdict, what, { restoreFocus: options?.restoreFocus ?? back }),
    };
  }, [base]);
  return (
    <Menu position="bottom-end">
      <Menu.Target>
        <Button ref={button} size="xs" variant="default" rightSection={<IconChevronDown size={ICON.sm} aria-hidden />}>
          Actions
        </Button>
      </Menu.Target>
      <Menu.Dropdown>
        <HostContext.Provider value={host}>{children}</HostContext.Provider>
      </Menu.Dropdown>
    </Menu>
  );
}

/** One section of the menu. It draws nothing when none of its items is offered here. */
export function MenuSection({
  label,
  note,
  children,
}: Readonly<{
  label: string;
  /** What the section says of its items, after its name. */
  note?: string;
  children: ReactNode;
}>) {
  return (
    <div role="group" aria-label={label} className={classes.section}>
      <Menu.Label>
        {label}
        {note ? <span className={classes.note}>{note}</span> : null}
      </Menu.Label>
      {children}
    </div>
  );
}
