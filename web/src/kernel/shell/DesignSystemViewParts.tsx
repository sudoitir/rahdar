import type { ReactNode } from 'react';
import { Breadcrumbs, Button, Text } from '@mantine/core';
import { IconInbox, IconServer } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import galleryClasses from '../../ui/gallery/gallery.module.css';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { PageTrail } from '../../ui/PageTrail.ts';
import type { DemoSet } from '../../ui/gallery/demos.tsx';
import breadcrumb from './Breadcrumb.module.css';
import { NavGroup } from './NavGroup.tsx';
import { NavItem } from './NavItem.tsx';
import { SectionNav } from './SectionNav.tsx';

/**
 * The demos of the shell's own parts, which `ui/` may not import. The same shape as `UI_DEMOS`, typed against the
 * same registry. They link to the design-system page itself, so nothing here needs data or leaves the page.
 */
const PAGE = '/design-system';

const trail = (
  <nav aria-label="Breadcrumb" className={breadcrumb.line}>
    <Breadcrumbs separator="›" separatorMargin="xs" fz="xs">
      <Text size="xs" className={breadcrumb.dimmed}>
        Estate
      </Text>
      <Text size="xs" className={breadcrumb.dimmed}>
        Clusters
      </Text>
      <Text size="xs" className={breadcrumb.current} aria-current="page">
        eu-west
      </Text>
    </Breadcrumbs>
  </nav>
);

const icon = <IconServer size={ICON.md} aria-hidden="true" />;

function Rows({ collapsed = false }: Readonly<{ collapsed?: boolean }>) {
  return (
    <NavGroup label="Messaging" collapsed={collapsed}>
      <NavItem to={PAGE} current label="Queues" leading={icon} collapsed={collapsed} />
      <NavItem to={PAGE} current={false} label="Consumers" leading={icon} collapsed={collapsed} />
      <NavItem to={PAGE} current={false} label="Connections" leading={icon} collapsed={collapsed} />
    </NavGroup>
  );
}

function Frame({ rail = false, children }: Readonly<{ rail?: boolean; children: ReactNode }>) {
  return (
    <div className={rail ? `${galleryClasses.navFrame} ${galleryClasses.railFrame}` : galleryClasses.navFrame}>
      {children}
    </div>
  );
}

export const SHELL_DEMOS = {
  'page-header-breadcrumb': {
    default: () => (
      <PageTrail.Provider value={trail}>
        <PageHeader
          title="Queue ORDERS"
          description="Declared on 2 nodes."
          actions={<Button variant="default">Pause</Button>}
        />
      </PageTrail.Provider>
    ),
  },
  'nav-item': {
    default: () => (
      <Frame>
        <NavItem to={PAGE} current={false} label="Queues" />
      </Frame>
    ),
    current: () => (
      <Frame>
        <NavItem to={PAGE} current label="Queues" />
      </Frame>
    ),
    'with-leading': () => (
      <Frame>
        <NavItem to={PAGE} current={false} label="Inbox" leading={<IconInbox size={ICON.md} aria-hidden="true" />} />
      </Frame>
    ),
    disabled: () => (
      <Frame>
        <NavItem
          to={PAGE}
          current={false}
          label="Approvals"
          disabledReason="Needs the approvals.read permission on this cluster."
        />
      </Frame>
    ),
    collapsed: () => (
      <Frame rail>
        <NavItem to={PAGE} current label="Queues" leading={icon} collapsed />
        <NavItem to={PAGE} current={false} label="Consumers" leading={icon} collapsed />
      </Frame>
    ),
  },
  'nav-group': {
    default: () => (
      <Frame>
        <Rows />
      </Frame>
    ),
    collapsed: () => (
      <Frame rail>
        <Rows collapsed />
      </Frame>
    ),
  },
  'section-nav': {
    default: () => (
      <SectionNav
        label="Settings sections"
        keep={['part', 'state']}
        groups={[
          {
            id: 'general',
            label: 'General',
            tabs: [
              { id: 'security', title: 'Security', panel: <Text>Sign-in and session settings.</Text> },
              { id: 'retention', title: 'Retention', panel: <Text>How long history is kept.</Text>, aside: 'Unsaved' },
            ],
          },
          {
            id: 'estate',
            label: 'Estate',
            tabs: [{ id: 'clusters', title: 'Clusters', panel: <Text>The clusters Rahdar manages.</Text> }],
          },
        ]}
      />
    ),
  },
} satisfies DemoSet<'shell'>;
