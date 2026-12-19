import type { ReactNode } from 'react';
import { Breadcrumbs, Button, PasswordInput, Text, TextInput } from '@mantine/core';
import { IconInbox, IconServer } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import galleryClasses from '../../ui/gallery/gallery.module.css';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { PageTrail } from '../../ui/PageTrail.ts';
import { Notice } from '../../ui/Notice.tsx';
import { PublicCard } from '../auth/PublicLayout.tsx';
import type { DemoSet } from '../../ui/gallery/demos.tsx';
import breadcrumb from './Breadcrumb.module.css';
import { NavGroup } from './NavGroup.tsx';
import { FreshnessBannerView, type Shown } from './FreshnessBanner.tsx';
import { FreshnessMarkView } from './FreshnessMark.tsx';
import type { FreshnessState } from './useFreshnessState.ts';
import { NavItem } from './NavItem.tsx';
import layout from './RootLayout.module.css';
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

/** A fixed moment, so the captures of the freshness parts are the same every time. */
const AT = new Date('2026-01-01T14:02:11Z');
const noop = () => undefined;

const mark = (state: FreshnessState) => (
  <div className={galleryClasses.markFrame}>
    <FreshnessMarkView
      state={state}
      updatedAt={AT}
      pending={false}
      observed={1}
      paused={state === 'paused'}
      onTogglePause={noop}
    />
  </div>
);

const banner = (shown: Shown) => (
  <div className={galleryClasses.bannerFrame}>
    <FreshnessBannerView
      shown={shown}
      open
      pending={false}
      at="2026-01-01 14:02:11Z"
      message=""
      busy={false}
      onRetry={noop}
      onResume={noop}
    />
  </div>
);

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
    // The heading's text starts on the labels' edge, past the icons, as the sidebar sets it.
    sidebar: () => (
      <div className={`${galleryClasses.navFrame} ${layout.navbar} ${galleryClasses.sidebarFrame}`}>
        <Rows />
      </div>
    ),
  },
  'freshness-mark': {
    live: () => mark('live'),
    polling: () => mark('polling'),
    reconnecting: () => mark('reconnecting'),
    offline: () => mark('offline'),
    paused: () => mark('paused'),
  },
  'freshness-banner': {
    offline: () => banner('offline'),
    reconnecting: () => banner('reconnecting'),
    paused: () => banner('paused'),
  },
  'public-layout': {
    'sign-in': () => (
      <div className={galleryClasses.publicFrame}>
        <PublicCard title="Sign in" description="Sign in to continue.">
          <TextInput label="Username" />
          <PasswordInput label="Password" />
          <Button fullWidth>Sign in</Button>
        </PublicCard>
      </div>
    ),
    'second-factor': () => (
      <div className={galleryClasses.publicFrame}>
        <PublicCard
          title="Two-step verification"
          description="Confirm it is you with a second step."
          step={{ current: 2, total: 2 }}
        >
          <Notice tone="danger" title="Code not accepted">
            That code was not accepted. Enter the current code from your app, or use a recovery code.
          </Notice>
          <TextInput
            label="Code from your authenticator app"
            description="6 digits. The code changes every 30 seconds."
          />
          <Button fullWidth>Verify</Button>
        </PublicCard>
      </div>
    ),
    wide: () => (
      <div className={galleryClasses.publicFrame}>
        <PublicCard
          title="Set up two-step verification"
          description="Your role requires a second step when you sign in."
          width="wide"
        >
          <TextInput label="Code from your authenticator app" />
          <Button fullWidth>Confirm</Button>
        </PublicCard>
      </div>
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
