import { Button } from '@mantine/core';
import { Link, useParams } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { useCan } from '../auth/useCan.ts';
import { useManifest } from '../manifest.ts';
import { FocusHeading } from '../shell/FocusHeading.tsx';
import { bootState } from './boot.ts';

/** Why a plugin's page is not here, in words, by the state the server reports for it. */
function reasonFor(status: string | null | undefined, title: string): string {
  switch (status) {
    case 'disabled':
      return `${title} is installed but disabled.`;
    case 'uninstalled':
      return `${title} was uninstalled. Its data is kept until an administrator purges it.`;
    case 'failed':
      return `${title} failed to start.`;
    case 'incompatible':
      return `${title} does not support this version of ${branding.productShortName}.`;
    case 'needs_restart':
      return `${title} starts when ${branding.productShortName} next restarts.`;
    case 'activating':
      return `${title} is being installed or updated right now.`;
    default:
      return `${title} has no page at this address.`;
  }
}

/**
 * What an address under `/p/<id>/` shows when no plugin page answers it (ADR-0100): whether the
 * plugin is installed at all, and if so the state that keeps its page away — never a blank page
 * or a bare not-found. It is the shell's one layout for a page that is missing (ADR-0270): the heading, then an
 * `EmptyState`, whose first action is Open Plugins for an administrator and the way out to the estate for anyone else.
 */
export function PluginUnavailable() {
  const { pluginId } = useParams({ strict: false }) as { pluginId?: string; clusterId?: string };
  const manifest = useManifest().data ?? bootState().manifest;
  const { can } = useCan();
  const entry = manifest?.features.find((feature) => feature.origin === 'PLUGIN' && feature.id === pluginId);
  const title = entry?.title ?? pluginId ?? 'This plugin';
  const loadFailure = pluginId ? bootState().failures.get(pluginId) : undefined;

  let heading: string;
  let detail: string | undefined;
  if (manifest?.safeMode) {
    heading = `${branding.productShortName} started in safe mode`;
    detail = 'No plugin is running until an administrator restarts it normally.';
  } else if (!entry) {
    heading = `No plugin called ${pluginId ?? ''} is installed`;
  } else if (entry.status === 'active' && loadFailure) {
    heading = `${title} is running, but its screens could not be shown`;
    detail = `Its ${loadFailure}. The rest of ${branding.productShortName} is unaffected.`;
  } else {
    heading = reasonFor(entry.status, title);
    detail =
      entry.status === 'active' ? 'The address may be mistyped, or from another version of the plugin.' : undefined;
  }

  const admin = can('user:admin');
  const reload = entry?.status === 'active' && loadFailure;
  return (
    <Page>
      <FocusHeading />
      <PageHeader title={heading} description={detail} />
      <EmptyState
        kind="empty"
        title={manifest?.safeMode ? 'No plugin is running' : "This plugin's page is not available"}
        description={
          detail ??
          (admin
            ? 'Administration → Plugins shows what state it is in.'
            : 'An administrator can see its state under Administration → Plugins.')
        }
        action={
          <>
            {reload ? (
              <Button size="xs" variant="filled" onClick={() => globalThis.location.reload()}>
                Reload the page
              </Button>
            ) : null}
            {admin ? (
              <Button
                component={Link}
                to="/admin"
                search={{ tab: 'plugins', ...(entry ? { plugin: entry.id } : {}) } as never}
                size="xs"
                variant={reload ? 'default' : 'filled'}
              >
                Open Plugins
              </Button>
            ) : (
              <Button component={Link} to="/" size="xs" variant={reload ? 'default' : 'filled'}>
                Go to the estate
              </Button>
            )}
          </>
        }
      />
    </Page>
  );
}
