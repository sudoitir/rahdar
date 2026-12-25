import { Fragment } from 'react';
import { ActionIcon, Kbd, Popover, ScrollArea, Stack, Switch, Text, Tooltip } from '@mantine/core';
import { IconKeyboard } from '@tabler/icons-react';
import { Link, useParams } from '@tanstack/react-router';

import { ICON } from '../../ui/icons.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { Section } from '../../ui/Section.tsx';
import { withoutSingleKeys, useActiveShortcuts, type Shortcut } from '../../ui/shortcuts.ts';
import { useFeatures } from '../features.ts';
import { NAV_GROUPS } from '../nav/groups.ts';
import { useClusterPlace } from '../clusters/pluginClusters.ts';
import { offeredOn } from '../registry.ts';
import { useClusterKinds } from '../shell/useClusterSystem.ts';
import { featureStatus, supportedFeaturesLink } from '../shell/useClusterFeature.ts';
import { keyName } from './keys.ts';
import { setShortcutsHelpOpen, useShortcutsHelpOpen, useSingleKeyShortcuts } from './shortcuts.ts';
import classes from './ShortcutsHelp.module.css';
import { SEARCH_KEY, estateHotkeys, viewHotkeys } from './useKeySequences.ts';

function Keys({ keys }: Readonly<{ keys: string[][] }>) {
  return (
    <dd className={classes.keys}>
      {keys.map((combo, i) => (
        <Fragment key={combo.join('+')}>
          {i > 0 ? (
            <Text span size="xs" c="dimmed">
              or
            </Text>
          ) : null}
          <span className={classes.combo}>
            {combo.map((k, at) => (
              // The same key twice is a shortcut too (`g g`).
              <Kbd key={`${at}-${k}`} size="xs">
                {keyName(k)}
              </Kbd>
            ))}
          </span>
        </Fragment>
      ))}
    </dd>
  );
}

/** One group of shortcuts: what each does, in a line read at a glance, then the keys that do it. */
function Shortcuts({ title, rows }: Readonly<{ title: string; rows: Shortcut[] }>) {
  if (rows.length === 0) return null;
  return (
    <Section title={title} headingLevel={3}>
      <dl className={classes.list}>
        {rows.map((row) => (
          <Fragment key={row.what}>
            <dt className={classes.what}>{row.what}</dt>
            <Keys keys={row.keys} />
          </Fragment>
        ))}
      </dl>
    </Section>
  );
}

/**
 * Every keyboard shortcut, in one place (ADR-0109), with the switch that turns the single-key ones
 * off: a header button and the popover it opens, like the refresh control beside it. `?` opens the
 * same popover; the button keeps it reachable when the single-key shortcuts are off.
 *
 * What works on every page and what the parts on screen answer come first, as they registered it (`useShortcuts`), so
 * a key that does nothing here is not listed. Then the views, grouped by level (ADR-0270): in a cluster, "This cluster · <heading>" lists only the views that cluster has,
 * with one line saying how many it has not and where to read why; on an estate page, the estate's letters come first
 * and the cluster's views follow as "In a cluster · <heading>", every one of them.
 */
export function ShortcutsHelp() {
  const opened = useShortcutsHelpOpen();
  const [enabled, setEnabled] = useSingleKeyShortcuts();
  const features = useFeatures();
  const { clusterId } = useParams({ strict: false }) as { clusterId?: string };
  const ledger = useClusterKinds(clusterId)?.features;
  const place = useClusterPlace(clusterId);
  const hotkeys = viewHotkeys(features, place);
  const estateRows = [...estateHotkeys(features).entries()]
    .filter(([key]) => key !== SEARCH_KEY)
    .map(([key, item]) => ({
      keys: [['g', key]],
      what: `Go to ${item.label}`,
    }));
  const byGroup = NAV_GROUPS.map((group) => ({
    group,
    rows: [...hotkeys.entries()]
      .filter(([, item]) => item.group === group.id && (!clusterId || place === 'plugin' || offeredOn(item, ledger)))
      .sort((a, b) => a[1].order - b[1].order)
      .map(([key, item]) => ({
        keys: [['g', key]],
        what: `Go to ${item.label}`,
      })),
  })).filter((g) => g.rows.length > 0);
  // Views this cluster has no letter for are not in the list above; how many there are, and where it says why.
  const absent = clusterId
    ? features
        .flatMap((feature) => feature.nav ?? [])
        .filter((item) => {
          const status = featureStatus(ledger, item.feature);
          return item.feature !== undefined && status.known && !status.visible;
        }).length
    : 0;
  const viewsTitle = (label: string) => (clusterId ? `This cluster · ${label}` : `In a cluster · ${label}`);
  const views = byGroup.map(({ group, rows }) => (
    <Shortcuts key={group.id} title={viewsTitle(group.label)} rows={rows} />
  ));
  const estate = <Shortcuts title="Estate pages" rows={estateRows} />;
  const active = useActiveShortcuts().map((group) => (
    <Shortcuts
      key={group.title}
      title={group.title}
      rows={enabled ? group.shortcuts : group.shortcuts.flatMap((shortcut) => withoutSingleKeys(shortcut) ?? [])}
    />
  ));
  return (
    <Popover
      opened={opened}
      onChange={setShortcutsHelpOpen}
      position="bottom-end"
      // Never wider than the window, so at 200% zoom it still fits beside nothing.
      width="min(30rem, calc(100vw - 2 * var(--mantine-spacing-md)))"
      // Opened from the keyboard (?) as often as by pointer: it appears at once rather than animating in.
      transitionProps={{ duration: 0 }}
      trapFocus
      returnFocus
      // Its trigger sits in the fixed header and is never scrolled away; hiding a "detached" popover only
      // raced the position measurement and could leave it open but invisible.
      hideDetached={false}
    >
      <Popover.Target>
        <Tooltip label="Keyboard shortcuts (?)" position="bottom" disabled={opened}>
          <ActionIcon
            variant="subtle"

            aria-label="Keyboard shortcuts"
            aria-keyshortcuts="Shift+Slash"
            aria-expanded={opened}
            aria-haspopup="dialog"
            onClick={() => setShortcutsHelpOpen(!opened)}
          >
            <IconKeyboard size={ICON.lg} stroke={1.5} aria-hidden />
          </ActionIcon>
        </Tooltip>
      </Popover.Target>
      <Popover.Dropdown aria-label="Keyboard shortcuts" p={0}>
        <ScrollArea.Autosize mah="min(70vh, 40rem)" type="auto" scrollbars="y" offsetScrollbars="y">
          <Stack p="md">
            <Section title="Keyboard shortcuts">
              <Switch
                checked={enabled}
                onChange={(e) => setEnabled(e.currentTarget.checked)}
                label="Single-key shortcuts"
                data-autofocus
                description="Keys without ⌘ or Ctrl. Turn them off if you use speech input. Kept in this browser."
              />

              {active}

              {enabled ? (
                <>
                  {clusterId ? (
                    <>
                      {views}
                      {absent > 0 ? (
                        <Text size="sm" c="dimmed">
                          {absent} {absent === 1 ? 'view is' : 'views are'} not on this cluster.{' '}
                          <Link
                            to={supportedFeaturesLink(clusterId)}
                            className={linkClasses.link}
                            onClick={() => setShortcutsHelpOpen(false)}
                          >
                            Supported features
                          </Link>{' '}
                          says why.
                        </Text>
                      ) : null}
                      {estate}
                    </>
                  ) : (
                    <>
                      {estate}
                      {views}
                    </>
                  )}
                </>
              ) : (
                <Text size="sm" c="dimmed">
                  Single-key shortcuts are off. Turn them on above to go to views with <Kbd size="xs">g</Kbd> and a
                  letter.
                </Text>
              )}
            </Section>
          </Stack>
        </ScrollArea.Autosize>
      </Popover.Dropdown>
    </Popover>
  );
}
