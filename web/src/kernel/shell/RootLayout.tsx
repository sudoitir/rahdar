import { useEffect, useEffectEvent } from 'react';
import { AppShell, Kbd, Tooltip, UnstyledButton } from '@mantine/core';
import { spotlight } from '@mantine/spotlight';
import { IconSearch } from '@tabler/icons-react';
import { useDocumentTitle } from '@mantine/hooks';
import { Link, Outlet, useLocation, useNavigate, useParams } from '@tanstack/react-router';

import styles from './RootLayout.module.css';
import { branding } from '../../branding.ts';
import { useMe } from '../auth/api.ts';
import { usePreferences } from '../preferences/usePreferences.ts';
import { usePluginsChanged } from '../plugins/usePluginsChanged.tsx';
import { useSlot } from '../slots.ts';
import { BreakGlassBanner } from '../approvals/BreakGlassBanner.tsx';
import { useGateStatus } from '../approvals/api.ts';
import { InboxBell } from '../inbox/InboxBell.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { ClusterViewNav } from './ClusterViewNav.tsx';
import { CommandPalette } from './CommandPalette.tsx';
import { FreshnessBanner } from './FreshnessBanner.tsx';
import { FreshnessMark } from './FreshnessMark.tsx';
import { UpdateChip } from '../updates/UpdateChip.tsx';
import { Breadcrumb } from './Breadcrumb.tsx';
import { EstateNav } from './EstateNav.tsx';
import { Lockup } from './Lockup.tsx';
import { NavScroll } from './NavScroll.tsx';
import { NavToggle } from './NavToggle.tsx';
import { UserMenu } from './UserMenu.tsx';
import { useNavCollapsed } from './useNavCollapsed.ts';
import { ActionHostProvider } from '../actions/ActionHost.tsx';
import { useCurrentView } from '../nav/currentView.ts';
import { useEstateView } from '../nav/estateNav.ts';
import { useEstateStream } from '../stream/useEstateStream.ts';
import { useTitleParts } from './pageTitle.ts';
import { SavedViews } from '../views/SavedViews.tsx';
import { withoutWindow } from '../time/window.ts';
import { recordLastPlace } from './lastPlace.ts';
import { recordRecent } from './recents.ts';
import { modShortcut } from '../keyboard/keys.ts';
import { ShortcutsHelp } from '../keyboard/ShortcutsHelp.tsx';
import { useKeySequences } from '../keyboard/useKeySequences.ts';
import { ICON } from '../../ui/icons.ts';
import { PageTrail } from '../../ui/PageTrail.ts';

/**
 * Keeps the estate's one live stream open while an estate page is shown, for the plugins that listen on it. It is a
 * component of its own so it unmounts on entering a cluster, whose layout opens its own stream: a tab then holds at
 * most one.
 */
function EstateStream() {
  useEstateStream();
  return null;
}

const NAVBAR_ID = 'as-navbar';
const MAIN_ID = 'as-main';
const PUBLIC_PATHS = new Set(['/login', '/change-password', '/enrol-second-factor']);

/**
 * The desktop workspace chrome: a fixed header, the collapsible sidebar, and the routed detail column. The
 * header carries the place (the context switcher, ADR-0270) and the sidebar the views of the level the address is
 * on (ADR-0235): the open cluster's views (ADR-0034) or, on every other page, the estate's entries.
 * Desktop-first: no phone or tablet layout (ADR-0164).
 *
 * The sidebar collapses to an icon rail rather than disappearing: `AppShell`'s
 * own `collapsed` prop removes the navbar's width entirely, which is the wrong
 * shape for a rail that stays present with icons, so `navbar.width` switches
 * between two theme tokens (`--as-nav-w`, `--as-nav-rail-w`) instead. The switch
 * is instant: `AppShell` animates neither the navbar's width nor anything but the
 * main column's padding, so a transition only reflowed the whole page for its
 * length, and ⌘B is a keyboard action repeated all day. The rail is also what a
 * window narrower than 64rem gets (`useNavCollapsed`).
 */
export function RootLayout() {
  const { collapsed, forced, toggle } = useNavCollapsed();
  const { clusterId } = useParams({ strict: false }) as { clusterId?: string };
  const location = useLocation();
  const navigate = useNavigate();
  const isPublicRoute = PUBLIC_PATHS.has(location.pathname);
  const me = useMe();
  // Asked beside the session, not after it: the break-glass banner above every page is then in the first paint
  // instead of pushing the page down when it arrives.
  const gate = useGateStatus({ enabled: !isPublicRoute });
  const preferences = usePreferences(
    isPublicRoute || me.data?.mustChangePassword || me.data?.secondFactorEnrolmentRequired ? undefined : me.data?.id,
  );
  const header = useSlot('shell.header');
  const context = useSlot('shell.context');
  const navbar = useSlot('shell.navbar');

  useEffect(() => {
    if (isPublicRoute) return;
    if (me.isError && me.error.status === 401) {
      void navigate({ to: '/login' });
    } else if (me.data?.mustChangePassword && location.pathname !== '/change-password') {
      void navigate({ to: '/change-password' });
    } else if (me.data?.secondFactorEnrolmentRequired && !me.data.mustChangePassword) {
      // The session may enrol a second factor and do nothing else until it has (identity-and-sessions spec).
      void navigate({ to: '/enrol-second-factor' });
    }
  }, [isPublicRoute, me.isError, me.error, me.data, location.pathname, navigate]);

  // Every tab says what it holds (ADR-0109): an operator with six Rahdar tabs open finds the one
  // on prod's Subscriptions without opening each.
  const view = useCurrentView();
  const estate = useEstateView();
  const titleParts = useTitleParts();
  useDocumentTitle(
    [
      titleParts.resource,
      view?.item?.label ?? estate?.item?.label,
      view ? titleParts.cluster : undefined,
      branding.productName,
    ]
      .filter(Boolean)
      .join(' · '),
  );

  // Every place visited feeds the palette's Recent group: a view, or the resource open in it.
  const recentLabel = view?.item ? titleParts.resource || view.item.label : undefined;
  // The search is part of the place (the open subscription), but a filter typed into it is not a new place:
  // the effect event reads it without making it a trigger.
  const record = useEffectEvent(() => {
    if (!view?.item || !recentLabel) return;
    recordRecent(view.clusterId, {
      label: recentLabel,
      kind: titleParts.resource ? `In ${view.item.label}` : `View · ${view.groupLabel ?? ''}`.replace(/ · $/, ''),
      to: location.pathname,
      search: withoutWindow((location.search ?? {}) as Record<string, unknown>),
    });
  });
  const recentCluster = view?.clusterId;
  const recentItem = view?.item;
  useEffect(() => {
    record();
  }, [recentCluster, recentItem, recentLabel, location.pathname]);

  // The estate's own pages feed the palette's Recent group too, under their own scope: an estate page is not a place
  // in any cluster, and a cluster's recents are not the estate's.
  const estateItem = estate?.item;
  const estateGroup = estate?.groupLabel;
  const recordEstate = useEffectEvent(() => {
    if (!estateItem) return;
    recordRecent('estate', {
      label: estateItem.label,
      kind: `Estate · ${estateGroup ?? ''}`.replace(/ · $/, ''),
      to: location.pathname,
      search: withoutWindow((location.search ?? {}) as Record<string, unknown>),
    });
  });
  useEffect(() => {
    recordEstate();
  }, [estateItem, location.pathname]);

  // The last place in a cluster is where choosing that cluster from the estate returns. Like a recent page, it is kept
  // without its time: coming back shows the window looked at now, not the one from then.
  const placeCluster = view?.clusterId;
  const placeName = titleParts.cluster;
  const placeLabel = view?.item?.label ?? 'Overview';
  useEffect(() => {
    if (!placeCluster || !placeName) return;
    recordLastPlace({
      clusterId: placeCluster,
      clusterName: placeName,
      label: placeLabel,
      to: location.pathname,
      search: withoutWindow((location.search ?? {}) as Record<string, unknown>),
    });
    // The search is part of the place, but a filter typed into it is not worth a write per keystroke.
    // oxlint-disable-next-line react-hooks/exhaustive-deps
  }, [placeCluster, placeName, placeLabel, location.pathname]);

  useKeySequences(toggle);
  usePluginsChanged();

  // Every hook above runs unconditionally on every render; only the JSX branches.
  if (isPublicRoute) {
    return <Outlet />;
  }

  if (me.isLoading || gate.isLoading || preferences.isLoading) {
    return <LoadingState label="Loading Rahdar" blockSize="100dvh" />;
  }

  if (me.isError || me.data?.mustChangePassword || me.data?.secondFactorEnrolmentRequired) {
    // The effect above is already navigating away; render nothing in the meantime.
    return null;
  }

  return (
    <AppShell
      header={{ height: 48 }}
      navbar={{ width: collapsed ? 'var(--as-nav-rail-w)' : 'var(--as-nav-w)', breakpoint: 0 }}
      padding={0}
      transitionDuration={0}
    >
      <a href={`#${MAIN_ID}`} className={styles.skipLink}>
        Skip to content
      </a>
      <AppShell.Header>
        <div className={styles.header}>
          <div className={styles.headerStart}>
            {/* Named by the product, not by its visible text: at 200% zoom the name is not drawn, and the mark has none. */}
            <Link to="/" className={styles.brand} aria-label={branding.productName}>
              <Lockup />
            </Link>
            <div className={styles.context}>
              {context.map(({ id, Component }) => (
                <Component key={id} />
              ))}
            </div>
          </div>
          {/* A visible way into the palette: a shortcut nobody can see is one nobody finds. */}
          <div className={styles.headerCentre}>
            {/* Named by what it does, not by its visible text: at 200% zoom the words are not drawn. */}
            <UnstyledButton
              className={styles.search}
              onClick={() => spotlight.open()}
              aria-label="Search or jump to…"
              aria-keyshortcuts="Meta+K Control+K"
            >
              <IconSearch size={ICON.md} stroke={1.5} aria-hidden />
              <span className={styles.searchText}>Search or jump to…</span>
              <Kbd size="xs" className={styles.kbd}>
                {modShortcut('K')}
              </Kbd>
            </UnstyledButton>
          </div>
          <Tooltip.Group openDelay={500} closeDelay={80}>
            <div className={styles.headerEnd}>
              {/* Indicators start the zone and grow into the space after them; the data's state and the console's
                  own controls end it and grow into the space before them. An indicator arriving, or the freshness
                  word changing, moves nothing else (ADR-0270). */}
              <div className={styles.indicators}>
                {header.map(({ id, Component }) => (
                  <Component key={id} />
                ))}
                <UpdateChip />
              </div>
              <div className={styles.controls}>
                <FreshnessMark />
                <InboxBell />
                <ShortcutsHelp />
                <UserMenu me={me.data} />
              </div>
            </div>
          </Tooltip.Group>
        </div>
      </AppShell.Header>

      <AppShell.Navbar id={NAVBAR_ID} p="xs" className={styles.navbar}>
        <Tooltip.Group openDelay={350} closeDelay={80}>
          <AppShell.Section grow component={NavScroll}>
            {navbar.map(({ id, Component }) => (
              <Component key={id} collapsed={collapsed} />
            ))}
            {clusterId ? (
              <ClusterViewNav clusterId={clusterId} collapsed={collapsed} />
            ) : (
              <>
                <EstateStream />
                <EstateNav collapsed={collapsed} />
              </>
            )}
          </AppShell.Section>
          <AppShell.Section className={styles.navFooter} data-collapsed={collapsed || undefined}>
            <NavToggle collapsed={collapsed} forced={forced} onToggle={toggle} controls={NAVBAR_ID} />
          </AppShell.Section>
        </Tooltip.Group>
      </AppShell.Navbar>

      <AppShell.Main id={MAIN_ID} className={styles.main}>
        <FreshnessBanner />
        <BreakGlassBanner />
        {/* The trail is drawn by the page's own header, above its h1. */}
        <PageTrail value={<Breadcrumb />}>
          {/* Row actions open their dialogs here on the estate's pages; a cluster's layout hosts its own. */}
          <ActionHostProvider>
            <SavedViews>
              <Outlet />
            </SavedViews>
          </ActionHostProvider>
        </PageTrail>
      </AppShell.Main>

      {/* Its own host: an action started here opens its dialog whatever page the palette was opened over. */}
      <ActionHostProvider>
        <CommandPalette />
      </ActionHostProvider>
    </AppShell>
  );
}
