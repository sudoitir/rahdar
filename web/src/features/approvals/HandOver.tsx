import { useState } from 'react';
import { Anchor, Button, Stack, Text } from '@mantine/core';

import { useCan } from '../../kernel/auth/useCan.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { useServerNow } from '../../kernel/time/time.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { Row, Rows } from '../../ui/ListRows.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import { useWithdraw, type HandOver, type Policy } from './api.ts';
import { counted, policies as policiesText } from './transfer.ts';

const WITHDRAW: ActionVerb = { verb: 'Withdraw', past: 'Withdrew', progressive: 'Withdrawing' };

/** This many are named at once, so the policies of this page stay in sight. */
const NAMED = 5;

const rolesOf = ({ given }: HandOver) => new Set(given.map((grant) => grant.roleId)).size;

/** What comes with the policies: the roles that get a permission, and the channels that are told. */
function alsoText(waiting: HandOver): string | null {
  const roles = rolesOf(waiting);
  const channels = waiting.noticeRoutes.length;
  const parts = [
    roles > 0 ? `${counted(roles, 'role gets', 'roles get')} approval permissions` : null,
    channels > 0 ? `${counted(channels, 'channel is', 'channels are')} told about requests` : null,
  ].filter((part) => part !== null);
  return parts.length > 0 ? `Then ${parts.join(' and ')}.` : null;
}

/**
 * The policies that a plugin or a file handed over, which decide here once the plugin is stopped, and the way to forget
 * them. Those of `here` are listed on the page already and stay whatever happens to the others.
 */
export function WaitingHandOver({ waiting, here }: Readonly<{ waiting: HandOver; here: readonly Policy[] }>) {
  const now = useServerNow(30_000);
  const { can } = useCan();
  const withdraw = useWithdraw();
  const [asking, setAsking] = useState(false);
  const [all, setAll] = useState(false);

  const known = new Set(here.map((policy) => `${policy.id} ${policy.version}`));
  const coming = waiting.policies.filter((policy) => !known.has(`${policy.id} ${policy.version}`));
  const cut = !all && coming.length > NAMED + 1;
  const roles = rolesOf(waiting);
  const verdict = permissionGate(roles === 0 || can('user:admin'), 'user:admin', { scope: 'installation' });
  const also = alsoText(waiting);

  const run = () =>
    withdraw.mutate(undefined, {
      onSuccess: () => {
        notify.succeeded({ action: WITHDRAW, subject: 'the policies that waited' });
        setAsking(false);
      },
      onError: (error) =>
        notify.settle(error, {
          action: WITHDRAW,
          subject: 'the policies that wait',
          cause: error.message,
          next: 'They still wait.',
        }),
    });

  return (
    <Section
      title="Waiting to take over"
      headingLevel={3}
      actions={
        <PermissionGate verdict={verdict} what="withdrawing them">
          <Button variant="default" size="xs" disabled={verdict.kind === 'blocked'} onClick={() => setAsking(true)}>
            Withdraw…
          </Button>
        </PermissionGate>
      }
    >
      <Text size="sm" c="dimmed">
        Handed over by {waiting.handedOverBy ?? 'the plugin'}, <Ago at={waiting.handedOverAt} now={now} />. {also}
      </Text>
      {coming.length > 0 ? (
        <div>
          <Rows label="Policies waiting to take over">
            {(cut ? coming.slice(0, NAMED) : coming).map((policy) => (
              <Row key={policy.id} title={<Text size="sm">{policy.name}</Text>} facts={policy.says} action={null} />
            ))}
          </Rows>
          {cut ? (
            <Anchor component="button" type="button" size="sm" mt="xs" onClick={() => setAll(true)}>
              Show all {coming.length}
            </Anchor>
          ) : null}
        </div>
      ) : null}
      <ConfirmDialog
        opened={asking}
        onClose={() => setAsking(false)}
        title="Withdraw what waits?"
        tone="danger"
        confirmLabel={coming.length > 0 ? `Withdraw ${policiesText(coming.length)}` : 'Withdraw'}
        pending={withdraw.isPending}
        consequence={
          <Stack gap="sm">
            <Text size="sm">
              Once the plugin is disabled, nothing it held needs approval, unless a policy here covers it.
            </Text>
            {roles > 0 ? (
              <Text size="sm">
                {counted(roles, 'role loses', 'roles lose')} the approval permissions that came with it.
              </Text>
            ) : null}
          </Stack>
        }
        onConfirm={run}
      />
    </Section>
  );
}
