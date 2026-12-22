import type { ReactNode } from 'react';
import { Button, Group } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { MANAGE, useHandOver } from './api.ts';
import classes from './Policies.module.css';

/** The way back from a policy to all of them. */
export function AllPolicies() {
  return (
    <Link to="/admin" search={{ tab: 'approvals' } as never} className={classes.parent}>
      Approvals
    </Link>
  );
}

function AdminLink({ tab, plugin, children }: Readonly<{ tab: string; plugin?: string; children: string }>) {
  return (
    <Button component={Link} to="/admin" search={{ tab, plugin } as never} variant="default" size="xs">
      {children}
    </Button>
  );
}

/** For somebody who may not read the policies: what they lack, and who can give it. */
export function NotAllowed() {
  return (
    <Notice tone="neutral" title="You cannot see the policies">
      It needs the {MANAGE} permission. An administrator can grant it to one of your roles.
    </Notice>
  );
}

/** A plugin decides, so a policy written here holds nothing for as long as it does; its own can move here. */
export function PluginDecides({ plugin, importing = false }: Readonly<{ plugin: string; importing?: boolean }>) {
  const waiting = useHandOver(plugin)?.policies.length ?? 0;
  return (
    <Notice
      tone="info"
      title={`The plugin ${plugin} decides`}
      action={
        <AdminLink tab="plugins" plugin={plugin}>
          Open plugin
        </AdminLink>
      }
    >
      {importing
        ? 'What you import waits, and takes over once you disable the plugin.'
        : 'It says which changes need a second person. Policies here hold nothing while it is enabled.'}
      {waiting > 0 && !importing ? ' Its own policies decide here once you disable it.' : null}
    </Notice>
  );
}

/**
 * Why a policy cannot be created now, in the server's own words, with the page that fixes it. A failure of another kind
 * reads as one.
 */
export function Blocker({ error, onRetry }: Readonly<{ error: unknown; onRetry: () => void }>) {
  const words = error instanceof Error ? error.message : '';
  const again = (
    <Button variant="default" size="xs" onClick={onRetry}>
      Check again
    </Button>
  );
  const blocked = (title: string, action: ReactNode) => (
    <Notice tone="warning" title={title} action={action}>
      {words}
    </Notice>
  );
  switch (problemSlug(error)) {
    case 'approver-quorum':
      return blocked(
        'More people have to be able to approve',
        <Group gap="xs">
          <AdminLink tab="users">Open users</AdminLink>
          <AdminLink tab="roles">Open roles</AdminLink>
          {again}
        </Group>,
      );
    case 'approval-releases-differ':
      return blocked(
        'The upgrade is not finished',
        <Group gap="xs">
          <AdminLink tab="updates">Open updates</AdminLink>
          {again}
        </Group>,
      );
    case 'approval-provider-decides':
      return blocked('A plugin decides', <AdminLink tab="plugins">Open plugins</AdminLink>);
    default:
      return <ErrorState variant="inline" error={error} onRetry={onRetry} />;
  }
}
