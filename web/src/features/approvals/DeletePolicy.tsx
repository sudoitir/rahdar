import { Stack, Text } from '@mantine/core';
import { useNavigate } from '@tanstack/react-router';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { heldOf } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useChangePolicy, useDecider, usePolicyPreview, type Policy } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

const DELETE: ActionVerb = { verb: 'Delete', past: 'Deleted', progressive: 'Deleting' };

const requests = (count: number) => `${formatNumber(count)} open ${count === 1 ? 'request' : 'requests'}`;

const sentence = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);

/** What deleting the last policy does to the requests that are open. */
function cancelled(count: number): string {
  if (count === 0) return 'No request is open.';
  return `${requests(count)} ${count === 1 ? 'is' : 'are'} cancelled.`;
}

/**
 * Deletes a policy, by holding. The last one is another matter: it turns approvals off and cancels what waits, so the
 * dialog and its button say so, with how many. The deletion itself is held like any change of a policy.
 */
export function DeletePolicy({
  policy,
  opened,
  onClose,
}: Readonly<{ policy: Policy; opened: boolean; onClose: () => void }>) {
  const navigate = useNavigate();
  const change = useChangePolicy();
  const { plugin } = useDecider();
  const asked = { kind: 'delete', policyId: policy.id, baseVersion: policy.version } as const;
  const preview = usePolicyPreview(opened ? asked : null);
  // The server counts them only for the last policy, so having a number is also what says it is the last.
  const count = plugin ? undefined : (preview.data?.cancelsRequests ?? undefined);
  const last = count !== undefined;
  const held = preview.data?.outcome === 'HOLD';

  const close = () => {
    change.reset();
    onClose();
  };
  const run = () =>
    change.mutate(asked, {
      onSuccess: () => {
        notify.succeeded({ action: DELETE, subject: `policy "${policy.name}"` });
        onClose();
        void navigate({ to: '/admin', search: { tab: 'approvals' } } as never);
      },
      onError: (error) => {
        if (!heldOf(error)) return;
        notify.settle(error, {
          action: DELETE,
          subject: `policy "${policy.name}"`,
          cause: error.message,
          next: '',
          onHeld: close,
        });
      },
    });

  let blocked: string | undefined;
  if (preview.data?.outcome === 'DENY') blocked = preview.data.reason ?? 'The deletion would be refused now.';
  else if (preview.isError && problemSlug(preview.error) === 'stale-preview') {
    blocked = 'Somebody changed this policy. Close this and read it again.';
  } else if (preview.isError) blocked = preview.error.message;

  let what = 'delete policy';
  if (last) what = count > 0 ? `turn approvals off and cancel ${requests(count)}` : 'turn approvals off';
  let consequence = 'What it covers runs at once, unless another policy holds it. Requests it holds keep waiting.';
  if (plugin) consequence = 'A plugin decides, so this policy holds nothing now.';
  // Without an answer it may be the last one, so nothing is claimed either way.
  if (!preview.data) consequence = 'What this takes with it is not known yet.';
  if (last) consequence = `It is the last policy: no change needs a second person any more. ${cancelled(count)}`;

  return (
    <ConfirmDialog
      opened={opened}
      onClose={close}
      title={`Delete ${policy.name}?`}
      tone="danger"
      confirmLabel={held ? `Ask to ${what}` : sentence(what)}
      blocked={blocked}
      pending={change.isPending || preview.isPending}
      consequence={
        <Stack gap="sm">
          <Text size="sm">{consequence}</Text>
          {held ? <Text size="sm">A second person must approve the deletion first.</Text> : null}
          {change.error && !heldOf(change.error) ? <ErrorState variant="inline" error={change.error} /> : null}
        </Stack>
      }
      onConfirm={run}
    />
  );
}
