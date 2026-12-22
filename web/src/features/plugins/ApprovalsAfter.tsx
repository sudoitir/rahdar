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
}: Readonly<{ obstacles: PluginApprovalsView['obstacles']; passedBy: boolean }>) {
  if (obstacles.length === 0) return null;
  return (
    <Notice tone="warning" title={passedBy ? 'Break-glass passes this by' : 'It cannot be stopped yet'}>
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
