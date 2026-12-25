import { Link } from '@tanstack/react-router';

import { useCan } from '../../../kernel/auth/useCan.ts';
import { PLUGIN_STATE } from '../../../kernel/clusters/estateClusters.ts';
import linkClasses from '../../../ui/InlineLink.module.css';
import { Notice } from '../../../ui/Notice.tsx';
import type { PluginClusterSummary } from './api.ts';

/** Why nobody looks after the cluster now, and where an administrator puts it right. Nothing while its plugin runs. */
export function PluginUnavailableNotice({ cluster }: Readonly<{ cluster: PluginClusterSummary }>) {
  const { can } = useCan();
  if (cluster.pluginState === 'RUNNING') return null;
  const admin = can('user:admin');
  return (
    <Notice
      tone={cluster.pluginState === 'STARTING' ? 'info' : 'warning'}
      title={PLUGIN_STATE[cluster.pluginState].word}
      action={
        admin ? (
          <Link to="/admin" search={{ tab: 'plugins', plugin: cluster.pluginId } as never} className={linkClasses.link}>
            Open Plugins
          </Link>
        ) : undefined
      }
    >
      {PLUGIN_STATE[cluster.pluginState].reason} The cluster stays registered, and nobody checks it until the plugin
      runs.
      {admin ? '' : ' Ask an administrator.'}
    </Notice>
  );
}
