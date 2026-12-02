import { useParams } from '@tanstack/react-router';

import { SectionNav } from '../../kernel/shell/SectionNav.tsx';
import { useClusterSlot } from '../../kernel/shell/useClusterSlot.ts';
import { CLUSTER_SETTINGS_GROUPS } from '../../kernel/slots.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';

/**
 * A cluster's Settings page (ADR-0235): only what is about this cluster — its connection, what the connection can
 * do, its system's own sections, what plugins add for a cluster, and removing it, last. Rahdar's own settings apply
 * to every cluster and are the estate's Settings. Each section gates its own controls by the permission it needs on
 * this cluster. The open section is in the address.
 */
export function ClusterSettingsPage() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const sections = useClusterSlot('settings.sections', clusterId);

  const groups = CLUSTER_SETTINGS_GROUPS.map((group) => ({
    ...group,
    tabs: sections
      .filter((section) => (section.group ?? 'plugins') === group.id)
      .map(({ id, title, Component }) => ({
        id,
        title: title ?? id,
        panel: (
          <Section title={title ?? id}>
            <Component clusterId={clusterId} />
          </Section>
        ),
        preload: (Component as { preload?: () => void }).preload,
      })),
  }));

  return (
    <Page>
      <PageHeader
        title="Settings"
        description="This cluster's connection and what it can do. What applies to every cluster is under Settings in the estate."
      />
      <SectionNav label="Cluster settings sections" groups={groups} />
    </Page>
  );
}
