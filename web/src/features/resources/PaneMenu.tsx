import { useEffect, useEffectEvent, useState, type ReactNode } from 'react';
import { Button, Menu } from '@mantine/core';
import { IconDots } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';

/**
 * The "…" of an open pane. A list that refreshes may offer another row while this menu is open, and the item pressed next
 * would then act on that one: `onHold` says when the page must keep what it shows, and when it no longer has to.
 */
export function PaneMenu({
  name,
  onHold,
  children,
}: Readonly<{ name: string; onHold: (held: boolean) => void; children: ReactNode }>) {
  const [opened, setOpened] = useState(false);
  const hold = useEffectEvent(onHold);
  useEffect(() => {
    if (!opened) return undefined;
    hold(true);
    // Also when the pane goes away with its menu open.
    return () => hold(false);
  }, [opened]);
  return (
    <Menu position="bottom-end" opened={opened} onChange={setOpened}>
      <Menu.Target>
        <Button size="xs" variant="default" px="sm" aria-label={`Actions for ${name}`}>
          <IconDots size={ICON.md} aria-hidden />
        </Button>
      </Menu.Target>
      <Menu.Dropdown>{children}</Menu.Dropdown>
    </Menu>
  );
}
