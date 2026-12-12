import { useState } from 'react';
import { Button, Group, Popover, Stack, Text, VisuallyHidden } from '@mantine/core';
import { IconArrowUp } from '@tabler/icons-react';
import { Link } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { Notice } from '../../ui/Notice.tsx';
import { ICON } from '../../ui/icons.ts';
import { agoWords, SOURCE_NAME, upgradeGuideHref } from './releases.ts';
import { useReleaseCheck } from './useReleaseCheck.ts';
import classes from './UpdateChip.module.css';

const plural = (count: number, word: string) => `${count} ${word}${count === 1 ? '' : 's'}`;

/**
 * In the header, for an administrator only, when a newer stable release is out: the newest version, and in words
 * when a release between here and there has breaking changes. It asks nobody until it has something to say,
 * and it never says anything about a failed look: offline is normal, and the Updates tab holds the reason.
 */
export function UpdateChip() {
  const check = useReleaseCheck();
  const [opened, setOpened] = useState(false);
  const { latest, newer, breakingCount } = check;
  if (!check.enabled || !latest || newer.length === 0 || check.skipped) return null;

  const name = branding.productShortName;
  const breaking = breakingCount > 0;
  const behind = plural(newer.length, 'release');
  const notesUrl = newer.length === 1 ? latest.url : branding.releasesUrl;
  const released = latest.publishedAt ? Date.now() - new Date(latest.publishedAt).getTime() : null;

  return (
    <div className={classes.slot}>
      <Popover
        opened={opened}
        onChange={setOpened}
        width="22rem"
        position="bottom-start"
        trapFocus
        returnFocus
        hideDetached={false}
        transitionProps={{ transition: 'fade', duration: 150, timingFunction: 'cubic-bezier(0.23, 1, 0.32, 1)' }}
      >
        <Popover.Target>
          <button
            type="button"
            className={classes.chip}
            data-breaking={breaking || undefined}
            onClick={() => setOpened((value) => !value)}
          >
            <IconArrowUp size={ICON.sm} stroke={1.75} aria-hidden />
            {latest.version}
            {breaking ? ' · breaking' : null}
            <VisuallyHidden>{`, a newer ${name} release is available`}</VisuallyHidden>
          </button>
        </Popover.Target>
        <Popover.Dropdown>
          <Stack gap="sm">
            <Text fw="strong">
              {name} {latest.version} is out
            </Text>
            <Text size="sm">
              You run {check.running} · {behind} behind
              {released === null ? '' : ` · newest released ${agoWords(released)}`}
            </Text>
            {breaking ? (
              <Notice title="Breaking changes" tone="warning">
                {breakingCount} of the releases you would skip {breakingCount === 1 ? 'has' : 'have'} breaking changes.
                Read them before upgrading.
              </Notice>
            ) : null}
            <Group gap="xs">
              <Button
                component="a"
                href={upgradeGuideHref(check.running, latest.version)}
                target="_blank"
                rel="noopener noreferrer"
                size="xs"
              >
                How to upgrade
              </Button>
              <Button
                component="a"
                href={notesUrl}
                target="_blank"
                rel="noopener noreferrer"
                size="xs"
                variant="default"
              >
                Release notes
              </Button>
              <Button
                size="xs"
                variant="subtle"
                onClick={() => {
                  setOpened(false);
                  check.skip();
                }}
              >
                Skip this version
              </Button>
            </Group>
            <Text size="xs" c="dimmed" className={classes.footer}>
              <span>
                Checked {check.checkedAt === null ? '' : agoWords(Date.now() - check.checkedAt)} via{' '}
                {check.source ? SOURCE_NAME[check.source] : 'GitHub'} ·
              </span>
              <Link to="/settings" search={{ tab: check.settingsTab } as never} onClick={() => setOpened(false)}>
                Turn off in Settings
              </Link>
            </Text>
          </Stack>
        </Popover.Dropdown>
      </Popover>
    </div>
  );
}
