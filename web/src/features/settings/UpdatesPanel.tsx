import { useState } from 'react';
import { Anchor, Button, Group, Stack, Text, VisuallyHidden } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import {
  breakingSentence,
  compareCalVer,
  SITE_HOST,
  upgradeGuideHref,
  type Release,
} from '../../kernel/updates/releases.ts';
import { useReleaseCheck } from '../../kernel/updates/useReleaseCheck.ts';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';

const NOT_CHECKED = 'Not checked yet';

const plural = (count: number, word: string) => `${count} ${word}${count === 1 ? '' : 's'}`;

/** Administration tab: whether a newer release is out, what this browser asked to find out, and a way to ask now. */
export function UpdatesPanel() {
  const check = useReleaseCheck();
  const [announcement, setAnnouncement] = useState('');
  const { latest, newer, breakingCount, failure } = check;
  const settingLink = (text: string) => (
    <Anchor component={Link} to="/settings" search={{ tab: check.settingsTab } as never}>
      {text}
    </Anchor>
  );
  const undo = (label: string, onClick: () => void) => (
    <Anchor component="button" type="button" onClick={onClick}>
      {label}
    </Anchor>
  );

  async function checkNow() {
    if (check.isFetching) return;
    setAnnouncement('Checking for new releases…');
    const result = await check.checkNow();
    if (result.error) {
      setAnnouncement(`Could not check for new releases. ${result.error.message}.`);
    } else {
      const running = check.running;
      const count = running
        ? (result.data?.releases ?? []).filter((release: Release) => compareCalVer(release.version, running) > 0).length
        : 0;
      setAnnouncement(count === 0 ? 'Checked: up to date.' : `Checked: ${plural(count, 'newer release')} out.`);
    }
  }

  const running: DescriptionItem = {
    term: 'Running version',
    value: check.running ?? 'Nightly or local build',
  };
  let items: DescriptionItem[];
  if (check.disabledBecause === 'build') {
    items = [running, { term: 'Status', value: <StatusBadge>Not checked for nightly or local builds</StatusBadge> }];
  } else if (check.disabledBecause === 'setting') {
    items = [
      running,
      {
        term: 'Status',
        value: (
          <Stack gap="xs" align="flex-start">
            <StatusBadge>Checking is turned off</StatusBadge>
            <Text size="sm">{settingLink('Turn it on in Settings')}</Text>
          </Stack>
        ),
      },
    ];
  } else if (check.disabledBecause === 'permission') {
    items = [
      running,
      {
        term: 'Status',
        value: <Text size="sm">Only users who may change settings are told about new releases (settings:write).</Text>,
      },
    ];
  } else {
    let status;
    if (failure) {
      status = <StatusBadge tone="warning">Check failed</StatusBadge>;
    } else if (newer.length > 0) {
      status = (
        <StatusBadge tone={breakingCount > 0 ? 'warning' : 'neutral'}>
          {`${plural(newer.length, 'newer release')}${breakingCount > 0 ? `, ${breakingCount} with breaking changes` : ''}`}
        </StatusBadge>
      );
    } else if (latest) {
      status = <StatusBadge>Up to date</StatusBadge>;
    } else if (check.isFetching) {
      status = <Text size="sm">Checking…</Text>;
    } else {
      status = <StatusBadge>{NOT_CHECKED}</StatusBadge>;
    }
    let lastChecked = NOT_CHECKED;
    if (check.checkedAt !== null) lastChecked = `${absoluteLabel(check.checkedAt)} from ${SITE_HOST}`;
    else if (failure) lastChecked = 'Never succeeded';
    let newest = NOT_CHECKED;
    if (latest)
      newest = `${latest.version}${latest.publishedAt ? `, released ${absoluteLabel(latest.publishedAt)}` : ''}`;
    else if (failure) newest = 'Unknown';
    items = [running, { term: 'Newest release', value: newest }, { term: 'Last checked', value: lastChecked }];
    if (check.skipped && check.skippedVersion) {
      items.push({
        term: 'Skipped',
        value: (
          <Group gap="sm">
            <Text size="sm" span>
              {check.skippedVersion}
            </Text>
            {undo('Show it again', check.unskip)}
          </Group>
        ),
      });
    }
    if (check.failureHiddenUntil !== null) {
      items.push({
        term: 'Failure notice',
        value: (
          <Group gap="sm">
            <Text size="sm" span>
              {`Hidden until ${absoluteLabel(check.failureHiddenUntil)}`}
            </Text>
            {undo('Show it again', check.showFailure)}
          </Group>
        ),
      });
    }
    items.push({ term: 'Status', value: status });
  }

  const breakingText = breakingSentence(newer);
  const checking = check.enabled && check.disabledBecause === null;

  return (
    <Section
      title="Updates"
      description={`Whether a newer stable ${branding.productShortName} release is out. Only administrators are told, in their own browser.`}
    >
      <Stack gap="md">
        <DescriptionList items={items} />
        {checking && breakingText ? (
          <Notice title="Breaking changes" tone="warning">
            {breakingText}
          </Notice>
        ) : null}
        {checking && failure ? (
          <Notice title="Could not check" tone="neutral">
            {failure.cause}. Being offline is normal for an installation behind a firewall; nothing else is affected,
            and the next look happens within a day.
          </Notice>
        ) : null}
        {checking ? (
          <Group gap="xs">
            {newer.length > 0 && latest ? (
              <>
                <Button
                  component="a"
                  href={upgradeGuideHref(check.running, latest.version)}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  How to upgrade
                </Button>
                <Button
                  component="a"
                  href={newer.length === 1 ? latest.url : branding.releasesUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  variant="default"
                >
                  Release notes
                </Button>
              </>
            ) : null}
            <Button
              variant="default"
              aria-busy={check.isFetching}
              aria-disabled={check.isFetching || undefined}
              data-disabled={check.isFetching || undefined}
              onClick={() => void checkNow()}
            >
              {check.isFetching ? 'Checking…' : 'Check now'}
            </Button>
          </Group>
        ) : null}
        <VisuallyHidden role="status" aria-live="polite">
          {announcement}
        </VisuallyHidden>
        <Text size="sm" c="dimmed">
          Your browser asks {SITE_HOST}, the project's site, at most once a day. This server never contacts it.
        </Text>
      </Stack>
    </Section>
  );
}
