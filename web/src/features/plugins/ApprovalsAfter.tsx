import { useState } from 'react';
import { Anchor, Checkbox, List, Stack, Text } from '@mantine/core';

import { Notice } from '../../ui/Notice.tsx';
import type { PluginApprovalsView } from './api.ts';
import styles from './Plugins.module.css';
import { count } from './words.ts';

/** This many policies are named at once, so what follows them stays in sight. */
const NAMED = 5;

/** Who decides once the plugin is stopped. A plugin that handed nothing over may hold more than these policies do. */
function whoDecides(approvals: PluginApprovalsView): string {
  if (approvals.policies.length === 0) return 'No change needs approval afterwards.';
  return approvals.handedOverAt
    ? 'These policies decide afterwards:'
    : 'It handed nothing over. Only these policies decide afterwards:';
}

const DECIDE = 'approval:decide';

/**
 * How many roles gain or lose the right to approve. What a role got at the hand-over counts from the moment the plugin
 * stops, so it gains it then, unless it loses it at the same time.
 */
function whoMayApprove({ given, grants, takenBack }: PluginApprovalsView): string | null {
  const roles = (list: PluginApprovalsView['grants']) =>
    new Set(list.filter((grant) => grant.permission === DECIDE).map((grant) => grant.roleId));
  const losing = roles(takenBack);
  const gain = [...roles([...given, ...grants])].filter((role) => !losing.has(role)).length;
  const lose = losing.size;
  const gains = gain > 0 ? `${count(gain, 'role')} ${gain === 1 ? 'gains' : 'gain'}` : null;
  const verb = lose === 1 ? 'loses' : 'lose';
  if (lose === 0) return gains && `${gains} the right to approve.`;
  return gains
    ? `${gains} and ${lose} ${verb} the right to approve.`
    : `${count(lose, 'role')} ${verb} the right to approve.`;
}

/** The policies by name, the first few until all are asked for. */
function Policies({ policies }: Readonly<{ policies: PluginApprovalsView['policies'] }>) {
  const [all, setAll] = useState(false);
  // One more than fits is shown rather than counted: the button would take its line.
  const cut = !all && policies.length > NAMED + 1;
  return (
    <div>
      <List size="sm" aria-label="Policies that decide afterwards">
        {(cut ? policies.slice(0, NAMED) : policies).map((policy) => (
          <List.Item key={policy.id}>{policy.name}</List.Item>
        ))}
      </List>
      {cut ? (
        <Anchor component="button" type="button" size="sm" ms="md" onClick={() => setAll(true)}>
          Show all {policies.length}
        </Anchor>
      ) : null}
    </div>
  );
}

/** What is in the way of stopping it. Break-glass passes it by, and then it is only told. */
export function Obstacles({
  obstacles,
  passedBy,
  title = 'It cannot be stopped yet',
}: Readonly<{ obstacles: PluginApprovalsView['obstacles']; passedBy: boolean; title?: string }>) {
  if (obstacles.length === 0) return null;
  return (
    <Notice tone="warning" title={passedBy ? 'Break-glass passes this by' : title}>
      {obstacles.length === 1 ? (
        obstacles[0].message
      ) : (
        <ul className={styles.violations} aria-label="What is in the way">
          {obstacles.map((obstacle) => (
            <li key={obstacle.message}>{obstacle.message}</li>
          ))}
        </ul>
      )}
    </Notice>
  );
}

/** What stopping the plugin that decides about approvals leads to, and the tick it needs when changes would run unheld. */
export function ApprovalsAfter({
  approvals,
  accepted,
  missing,
  onAccept,
}: Readonly<{
  approvals: PluginApprovalsView;
  accepted: boolean;
  missing: boolean;
  onAccept: (accepted: boolean) => void;
}>) {
  const open = count(approvals.openRequests.length, 'open request');
  const approvers = whoMayApprove(approvals);
  return (
    <Stack gap="sm">
      <Stack gap="xs">
        <Text size="sm">{whoDecides(approvals)}</Text>
        {approvals.policies.length > 0 ? <Policies policies={approvals.policies} /> : null}
      </Stack>
      {approvals.notTaken.length > 0 ? (
        <Stack gap="xs">
          <Text size="sm">Not taken over:</Text>
          <List size="sm" aria-label="Policies that are not taken over">
            {approvals.notTaken.map((policy) => (
              <List.Item key={policy.id ?? policy.reason}>
                {policy.name ?? policy.id ?? 'Without a name'}
                <Text size="sm" c="dimmed">
                  {policy.reason}
                </Text>
              </List.Item>
            ))}
          </List>
        </Stack>
      ) : null}
      {approvals.noticeRoutes.length > 0 ? (
        <Stack gap="xs">
          <Text size="sm">Then told about requests:</Text>
          <List size="sm" aria-label="Channels that hear about requests">
            {approvals.noticeRoutes.map((route) => (
              <List.Item key={route.channelId}>{route.channel}</List.Item>
            ))}
          </List>
        </Stack>
      ) : null}
      {approvers ? <Text size="sm">{approvers}</Text> : null}
      {open ? <Text size="sm">{open} will be cancelled.</Text> : null}
      {approvals.needsConfirmation ? (
        <Checkbox
          checked={accepted}
          onChange={(e) => onAccept(e.currentTarget.checked)}
          label="Let changes run without approval"
          error={missing ? 'Tick this to continue.' : undefined}
        />
      ) : null}
    </Stack>
  );
}
