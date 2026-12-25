import type { ReactNode } from 'react';
import { Anchor, List, Stack, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { formatNumber } from '../../ui/number.ts';
import type { AuditOutlook } from './api.ts';
import { count } from './words.ts';

type Destination = AuditOutlook['destinations'][number];

/** Whether it goes on, and what is lost to it, since a receiver that stays silent is found out last. */
function whereItStands(destination: Destination): string {
  const lost =
    destination.lost > 0
      ? ` ${formatNumber(destination.lost)} ${destination.lost === 1 ? 'entry is' : 'entries are'} lost to it.`
      : '';
  const again = destination.mayRepeat ? ' Its last batch may arrive twice, under other document ids.' : '';
  return destination.paused
    ? `Arrives paused. ${destination.pausedBecause ?? ''}${lost}${again}`.trim()
    : `Goes on with the next entry.${lost}${again}`;
}

function Named({ title, children }: Readonly<{ title: string; children: ReactNode }>) {
  return (
    <Stack gap="xs">
      <Text size="sm">{title}:</Text>
      <List size="sm" aria-label={title}>
        {children}
      </List>
    </Stack>
  );
}

function Policies({ title, policies }: Readonly<{ title: string; policies: AuditOutlook['policies'] }>) {
  return policies.length === 0 ? null : (
    <Named title={title}>
      {policies.map((policy) => (
        <List.Item key={policy.policyId}>{policy.policy}</List.Item>
      ))}
    </Named>
  );
}

/** What stays or ends of the plugin's holds. */
function holds({ activeHolds }: AuditOutlook): string {
  if (activeHolds == null) return 'It cannot say what it holds, so every audit record written until now stays held.';
  if (activeHolds === 0) return 'It holds no audit record.';
  return `Its ${count(activeHolds, 'hold')} ${activeHolds === 1 ? 'stays a legal hold' : 'stay legal holds'}.`;
}

/** What moves, for a plugin that hands its audit records over. */
export function AuditMoves({ audit }: Readonly<{ audit: AuditOutlook }>) {
  return (
    <Stack gap="sm">
      <Text size="sm">
        {branding.productName} goes on with its audit chain of {formatNumber(audit.chainEntries)} entries.{' '}
        {holds(audit)}
      </Text>
      {audit.replaces ? (
        <Text size="sm">
          The chain of {formatNumber(audit.replaces.entry)} entries here is replaced. It stays when one of its records
          would have no entry then.
        </Text>
      ) : null}
      {audit.differences ? (
        <Text size="sm" fw="strong">
          Its chain does not match the audit trail: {formatNumber(audit.differences.count)}{' '}
          {audit.differences.count === 1 ? 'finding' : 'findings'}, the first at entry{' '}
          {formatNumber(audit.differences.entry)}. {audit.differences.first} It is kept as it is, and every verification
          will report this. A record that is changed or deleted later may only be found then.
        </Text>
      ) : null}
      {audit.differences && audit.differences.kinds.length > 1 ? (
        <Named title="The first of each other kind">
          {audit.differences.kinds
            .filter(({ text }) => text !== audit.differences?.first)
            .map(({ code, text }) => (
              <List.Item key={code}>{text}</List.Item>
            ))}
        </Named>
      ) : null}
      {audit.destinations.length > 0 ? (
        <Named title="Destinations">
          {audit.destinations.map((destination) => (
            <List.Item key={destination.id}>
              {destination.name}
              <Text size="sm" c="dimmed">
                {whereItStands(destination)}
              </Text>
            </List.Item>
          ))}
        </Named>
      ) : null}
      {audit.gains.length > 0 ? (
        <Named title="Roles that gain a permission">
          {audit.gains.map((gain) => (
            <List.Item key={`${gain.roleId} ${gain.permission}`}>
              {gain.role}: {gain.permission}
            </List.Item>
          ))}
        </Named>
      ) : null}
      {audit.losses.length > 0 ? (
        <Named title="Lose the plugin's permissions">
          {audit.losses.map((loss, i) => (
            // Two API tokens may have the same name.
            <List.Item key={`${loss.holder} ${i}`}>
              {loss.token ? 'API token' : 'Role'} {loss.holder}
            </List.Item>
          ))}
        </Named>
      ) : null}
      <Policies
        title="Approval policies that hold the new operations too"
        policies={audit.policies.filter((policy) => policy.added.length > 0)}
      />
      <Policies
        title="Hold only some kinds of change, so maybe not the new operations"
        policies={audit.policies.filter((policy) => policy.onlyWith.length > 0)}
      />
      {audit.policiesElsewhere ? (
        <Text size="sm">
          Policies in {audit.policiesElsewhere} name the plugin&apos;s operations. Change them there, or these changes
          need no approval.
        </Text>
      ) : null}
    </Stack>
  );
}

/** To the alerts, whose rules say who is told when a delivery fails. */
export function AlertsLink() {
  return (
    <Anchor component={Link} to="/alerts" inherit>
      Add an audit delivery alert
    </Anchor>
  );
}

/** What nobody has afterwards. */
function Ends({ audit }: Readonly<{ audit: AuditOutlook }>) {
  return (
    <>
      {audit.alertChannels.length > 0 ? (
        <Text size="sm">
          Nobody is alerted about failed deliveries on {audit.alertChannels.join(', ')} any more. <AlertsLink />.
        </Text>
      ) : null}
      {audit.notCarried.length > 0 ? (
        <Named title="Not carried over">
          {audit.notCarried.map((what) => (
            <List.Item key={what}>{what}</List.Item>
          ))}
        </Named>
      ) : null}
    </>
  );
}

/** What stopping a plugin that keeps the audit trail leads to. Whatever is for good says so last, above the button. */
export function AuditAfter({ audit }: Readonly<{ audit: AuditOutlook }>) {
  if (audit.effect === 'PAUSE') {
    return (
      <Text size="sm">
        Its audit chain and destinations stand still, and no audit record is deleted until it is enabled again.
      </Text>
    );
  }
  return (
    <Stack gap="sm">
      {audit.effect === 'SWITCH' ? (
        <AuditMoves audit={audit} />
      ) : (
        <Text size="sm">Its audit chain and its destinations end. {holds(audit)}</Text>
      )}
      <Ends audit={audit} />
      {audit.effect === 'SWITCH' ? (
        <Text size="sm" fw="strong">
          There is no way back after this. Only a database backup from before undoes it.
        </Text>
      ) : null}
    </Stack>
  );
}
