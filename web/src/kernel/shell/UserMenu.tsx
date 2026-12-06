import { Avatar, Menu, Text, UnstyledButton, useMantineColorScheme, type MantineColorScheme } from '@mantine/core';
import { useState } from 'react';
import { Link, useNavigate } from '@tanstack/react-router';

import { useLogout, type MeView } from '../auth/api.ts';
import { useSlot } from '../slots.ts';
import { useDensity, type Density } from '../../ui/table/density.ts';
import classes from './UserMenu.module.css';

export interface UserMenuProps {
  me: MeView | undefined;
}

/**
 * The signed-in user's identity, account page, display choices, and logout
 * (identity-and-sessions spec). The colour scheme (ADR-0159) and the table density (ADR-0162) are
 * chosen here, each as one of its values; the command palette offers both as actions too.
 */
export function UserMenu({ me }: Readonly<UserMenuProps>) {
  const logout = useLogout();
  const navigate = useNavigate();
  const dialogs = useSlot('shell.userMenu');
  const [openDialog, setOpenDialog] = useState<string | null>(null);
  const [density, setDensity] = useDensity();
  const { colorScheme, setColorScheme } = useMantineColorScheme();

  if (!me) return null;

  return (
    <>
      <Menu position="bottom-end">
        <Menu.Target>
          <UnstyledButton aria-label="User menu" className={classes.trigger}>
            <Avatar radius="xl" size="var(--as-control-h-xs)">
              {me.username.slice(0, 2).toUpperCase()}
            </Avatar>
          </UnstyledButton>
        </Menu.Target>
        <Menu.Dropdown>
          <Menu.Label>
            <Text size="sm" fw="strong">
              {me.username}
            </Text>
          </Menu.Label>
          {/* Not wrapped in <Can>: every user has an account, and their own keys
            and password live there. */}
          <Menu.Item component={Link} to="/account">
            Account
          </Menu.Item>
          <Menu.Item component={Link} to="/design-system">
            Design system
          </Menu.Item>
          {dialogs.map(({ id, title }) => (
            <Menu.Item key={id} onClick={() => setOpenDialog(id)}>
              {title}
            </Menu.Item>
          ))}
          <Menu.Divider />
          {/* Each stays open on a choice: the change is seen in the page behind the menu, and may be undone. */}
          <Menu.Label>Colour scheme</Menu.Label>
          <Menu.RadioGroup value={colorScheme} onChange={(value) => setColorScheme(value as MantineColorScheme)}>
            <Menu.RadioItem value="auto">System</Menu.RadioItem>
            <Menu.RadioItem value="light">Light</Menu.RadioItem>
            <Menu.RadioItem value="dark">Dark</Menu.RadioItem>
          </Menu.RadioGroup>
          <Menu.Label>Table density</Menu.Label>
          <Menu.RadioGroup value={density} onChange={(value) => setDensity(value as Density)}>
            <Menu.RadioItem value="compact">Compact</Menu.RadioItem>
            <Menu.RadioItem value="comfortable">Comfortable</Menu.RadioItem>
          </Menu.RadioGroup>
          <Menu.Divider />
          <Menu.Item
            className={classes.danger}
            onClick={() => logout.mutate(undefined, { onSuccess: () => navigate({ to: '/login' }) })}
          >
            Log out
          </Menu.Item>
        </Menu.Dropdown>
      </Menu>
      {dialogs.map(({ id, Component }) => (
        <Component key={id} opened={openDialog === id} onClose={() => setOpenDialog(null)} />
      ))}
    </>
  );
}
