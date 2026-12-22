import { Checkbox, List, Stack, Text } from '@mantine/core';

import type { PluginApprovalsView } from './api.ts';
import { count } from './words.ts';

/** Who decides once the plugin is stopped. A plugin that handed nothing over may hold more than these policies do. */
function whoDecides(approvals: PluginApprovalsView): string {
  if (approvals.policies.length === 0) return 'No change needs approval afterwards.';
  return approvals.handedOverAt
    ? 'These policies decide afterwards:'
    : 'It handed nothing over. Only these policies decide afterwards:';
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
  return (
    <Stack gap="xs">
      <Text size="sm">{whoDecides(approvals)}</Text>
      {approvals.policies.length > 0 ? (
        <List size="sm" aria-label="Policies that decide afterwards">
          {approvals.policies.map((policy) => (
            <List.Item key={policy.id}>{policy.name}</List.Item>
          ))}
        </List>
      ) : null}
      {approvals.notTaken.length > 0 ? (
        <>
          <Text size="sm">Not taken over:</Text>
          <List size="sm" aria-label="Policies that are not taken over">
            {approvals.notTaken.map((policy) => (
              <List.Item key={policy.id ?? policy.reason}>{policy.name ?? policy.id ?? 'Without a name'}</List.Item>
            ))}
          </List>
        </>
      ) : null}
      {approvals.obstacles.length > 0 ? (
        <>
          <Text size="sm">This is in the way:</Text>
          <List size="sm" aria-label="What is in the way">
            {approvals.obstacles.map((obstacle) => (
              <List.Item key={obstacle.message}>{obstacle.message}</List.Item>
            ))}
          </List>
        </>
      ) : null}
      {approvals.noticeRoutes.length > 0 ? (
        <>
          <Text size="sm">These channels hear about requests from then on:</Text>
          <List size="sm" aria-label="Channels that hear about requests">
            {approvals.noticeRoutes.map((route) => (
              <List.Item key={route.channelId}>{route.channel}</List.Item>
            ))}
          </List>
        </>
      ) : null}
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
