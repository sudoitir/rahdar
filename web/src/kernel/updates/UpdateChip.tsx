import { useId, useState } from 'react';
import { Anchor, Button, Group, Popover, Stack, Text, VisuallyHidden } from '@mantine/core';
import { IconArrowUp, IconCloudOff } from '@tabler/icons-react';
import { Link } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { Notice } from '../../ui/Notice.tsx';
import { ICON } from '../../ui/icons.ts';
import { agoWords, breakingSentence, upgradeGuideHref } from './releases.ts';
import { useReleaseCheck } from './useReleaseCheck.ts';
import classes from './UpdateChip.module.css';

const plural = (count: number, word: string) => `${count} ${word}${count === 1 ? '' : 's'}`;

const TRANSITION = { transition: 'fade', duration: 150, timingFunction: 'cubic-bezier(0.23, 1, 0.32, 1)' } as const;

type Check = ReturnType<typeof useReleaseCheck>;

/**
 * In the header, for an administrator only: the newest version when a newer stable release is out, and in words
 * when a release between here and there has breaking changes; or, when the look itself failed and nothing newer
 * is known, a quiet icon that says so. It asks nobody until it has something to say.
 */
export function UpdateChip() {
  const check = useReleaseCheck();
  if (!check.enabled) return null;
  const newerOut = check.latest !== null && check.newer.length > 0 && !check.skipped;
  const failed = !newerOut && check.failure !== null && check.failureHiddenUntil === null;
  if (!newerOut && !failed) return null;
  return (
    <div className={classes.slot}>{newerOut ? <NewerRelease check={check} /> : <CheckFailed check={check} />}</div>
  );
}

function NewerRelease({ check }: Readonly<{ check: Check }>) {
  const [opened, setOpened] = useState(false);
  const titleId = useId();
  const { latest, newer, breakingCount } = check;
  if (!latest) return null;

  const name = branding.productShortName;
  const breaking = breakingCount > 0;
  const behind = plural(newer.length, 'release');
  const notesUrl = newer.length === 1 ? latest.url : branding.releasesUrl;
  const released = latest.publishedAt ? Date.now() - new Date(latest.publishedAt).getTime() : null;

  return (
    <Popover
      opened={opened}
      onChange={setOpened}
      width="22rem"
      position="bottom-start"
      trapFocus
      returnFocus
      hideDetached={false}
      transitionProps={TRANSITION}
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
      <Popover.Dropdown aria-labelledby={titleId}>
        <Stack gap="sm">
          <Text id={titleId} size="md" fw="strong">
            {name} {latest.version} is out
          </Text>
          <Text size="sm">
            You run {check.running} · {behind} behind
            {released === null ? '' : ` · newest released ${agoWords(released)}`}
          </Text>
          {breaking ? (
            <Notice title="Breaking changes" tone="warning">
              {breakingSentence(newer)}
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
            <Button component="a" href={notesUrl} target="_blank" rel="noopener noreferrer" size="xs" variant="default">
              Release notes
            </Button>
          </Group>
          <Text size="xs" c="dimmed">
            {check.checkedAt === null ? 'Not checked yet' : `Checked ${agoWords(Date.now() - check.checkedAt)}`}
          </Text>
          <Group justify="space-between" gap="xs" wrap="nowrap">
            <Anchor
              component="button"
              type="button"
              size="xs"
              onClick={() => {
                setOpened(false);
                check.skip();
              }}
            >
              Skip {latest.version}
            </Anchor>
            <Anchor
              component={Link}
              to="/settings"
              search={{ tab: check.settingsTab } as never}
              size="xs"
              onClick={() => setOpened(false)}
            >
              Turn off in Settings
            </Anchor>
          </Group>
        </Stack>
      </Popover.Dropdown>
    </Popover>
  );
}

/** The look failed: not an alarm, since being offline is normal, but an administrator should know it is not working. */
function CheckFailed({ check }: Readonly<{ check: Check }>) {
  const [opened, setOpened] = useState(false);
  const titleId = useId();
  const title = "Can't check for updates";

  async function tryAgain() {
    if (check.isFetching) return;
    const result = await check.checkNow();
    if (!result.error) setOpened(false);
  }

  return (
    <Popover
      opened={opened}
      onChange={setOpened}
      width="22rem"
      position="bottom-start"
      trapFocus
      returnFocus
      hideDetached={false}
      transitionProps={TRANSITION}
    >
      <Popover.Target>
        <button type="button" className={classes.chip} data-icon onClick={() => setOpened((value) => !value)}>
          <IconCloudOff size={ICON.sm} stroke={1.75} aria-hidden />
          <VisuallyHidden>{title}</VisuallyHidden>
        </button>
      </Popover.Target>
      <Popover.Dropdown aria-labelledby={titleId}>
        <Stack gap="sm">
          <Text id={titleId} size="md" fw="strong">
            {title}
          </Text>
          <Text size="sm">{`${check.failure?.cause ?? ''}. Nothing else is affected.`}</Text>
          <Group gap="xs">
            <Button
              size="xs"
              variant="default"
              aria-busy={check.isFetching}
              aria-disabled={check.isFetching || undefined}
              data-disabled={check.isFetching || undefined}
              onClick={() => void tryAgain()}
            >
              {check.isFetching ? 'Trying…' : 'Try again'}
            </Button>
          </Group>
          <Group justify="space-between" gap="xs" wrap="nowrap">
            <Anchor
              component="button"
              type="button"
              size="xs"
              onClick={() => {
                setOpened(false);
                check.hideFailure();
              }}
            >
              Hide for 7 days
            </Anchor>
            <Anchor
              component={Link}
              to="/settings"
              search={{ tab: check.settingsTab } as never}
              size="xs"
              onClick={() => setOpened(false)}
            >
              Turn off in Settings
            </Anchor>
          </Group>
        </Stack>
      </Popover.Dropdown>
    </Popover>
  );
}
