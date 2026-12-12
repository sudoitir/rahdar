import { useState } from 'react';
import { Anchor, Button, Group, Stack, Text, VisuallyHidden } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { compareCalVer, SOURCE_HOST, SOURCE_NAME, upgradeGuideHref } from '../../kernel/updates/releases.ts';
import { useReleaseCheck } from '../../kernel/updates/useReleaseCheck.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';

const NOT_CHECKED = 'Not checked yet';

const plural = (count: number, word: string) => `${count} ${word}${count === 1 ? '' : 's'}`;

/** Administration tab: whether a newer release is out, what this browser asked to find out, and a way to ask now. */
export function UpdatesPanel() {
  const check = useReleaseCheck();
  const [announcement, setAnnouncement] = useState('');
  const { latest, newer, breakingCount } = check;
  const settingLink = (text: string) => (
    <Anchor component={Link} to="/settings" search={{ tab: check.settingsTab } as never}>
      {text}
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
        ? (result.data?.releases ?? []).filter((release) => compareCalVer(release.version, running) > 0).length
        : 0;
      setAnnouncement(count === 0 ? 'Checked: up to date.' : `Checked: ${plural(count, 'newer release')} out.`);
    }
  }

  const links = (
    <Group gap="xs">
      <Button
        component="a"
        href={upgradeGuideHref(check.running, latest?.version ?? null)}
        target="_blank"
        rel="noopener noreferrer"
        size="xs"
      >
        How to upgrade
      </Button>
      <Button
        component="a"
        href={newer.length === 1 && latest ? latest.url : branding.releasesUrl}
        target="_blank"
        rel="noopener noreferrer"
        size="xs"
        variant="default"
      >
        Release notes
      </Button>
    </Group>
  );

  let status;
  if (check.disabledBecause === 'build') {
    status = <StatusBadge>Not checked</StatusBadge>;
  } else if (check.disabledBecause === 'setting') {
    status = (
      <Stack gap="xs" align="flex-start">
        <StatusBadge>Checking is turned off</StatusBadge>
        <Text size="sm">{settingLink('Turn it on in Settings')}</Text>
      </Stack>
    );
  } else if (check.disabledBecause === 'permission') {
    status = <StatusBadge>Not checked</StatusBadge>;
  } else if (newer.length > 0) {
    status = (
      <Stack gap="xs" align="flex-start">
        <StatusBadge tone={breakingCount > 0 ? 'warning' : 'info'}>
          {`${plural(newer.length, 'newer release')}${breakingCount > 0 ? `, ${breakingCount} with breaking changes` : ''}`}
        </StatusBadge>
        {links}
      </Stack>
    );
  } else if (latest) {
    status = <StatusBadge>Up to date</StatusBadge>;
  } else if (check.isFetching) {
    status = <Text size="sm">Checking…</Text>;
  } else {
    status = <StatusBadge>{NOT_CHECKED}</StatusBadge>;
  }

  return (
    <Section
      title="Updates"
      description={`Whether a newer stable ${branding.productShortName} release is out. Only administrators are told, in their own browser.`}
    >
      <Stack gap="md">
        <DescriptionList
          items={[
            {
              term: 'Running version',
              value: check.running ?? 'This is a nightly or local build; releases are not checked.',
            },
            {
              term: 'Newest release',
              value: latest
                ? `${latest.version}${latest.publishedAt ? `, released ${absoluteLabel(latest.publishedAt)}` : ''}`
                : NOT_CHECKED,
            },
            {
              term: 'Last checked',
              value:
                check.checkedAt !== null && check.source
                  ? `${absoluteLabel(check.checkedAt)} via ${SOURCE_NAME[check.source]}`
                  : NOT_CHECKED,
            },
            { term: 'Status', value: status },
          ]}
        />
        {check.error ? (
          <Notice title="Could not check" tone="neutral">
            {check.error.message}. Being offline is normal for an installation behind a firewall; nothing else is
            affected, and the next look happens within a day.
          </Notice>
        ) : null}
        {check.enabled ? (
          <Group>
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
          Your browser asks {SOURCE_HOST.github}, or {SOURCE_HOST.site} when GitHub refuses, at most once a day. This
          server never contacts either.
        </Text>
      </Stack>
    </Section>
  );
}
