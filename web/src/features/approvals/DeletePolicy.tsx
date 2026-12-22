import { Stack, Text } from '@mantine/core';
import { useNavigate } from '@tanstack/react-router';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { heldOf } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useChangePolicy, useDecider, useOpenRequests, usePolicies, usePolicyPreview, type Policy } from './api.ts';

const DELETE: ActionVerb = { verb: 'Delete', past: 'Deleted', progressive: 'Deleting' };

const requests = (count: number, atLeast: boolean) =>
  `${atLeast ? 'at least ' : ''}${count.toLocaleString('en-US')} open ${count === 1 ? 'request' : 'requests'}`;

const sentence = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);

/** What deleting the last policy does to the requests that are open. */
function cancelled(open: ReturnType<typeof useOpenRequests>): string {
  if (!open.data) return 'Every open request is cancelled. Their number is unavailable.';
  if (open.data.count === 0 && !open.atLeast) return 'No request is open.';
  if (open.data.count === 0) return 'Every open request is cancelled. You can see none.';
  return `${sentence(requests(open.data.count, open.atLeast))} ${open.data.count === 1 ? 'is' : 'are'} cancelled.`;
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
  const policies = usePolicies(opened);
  const asked = { kind: 'delete', policyId: policy.id, baseVersion: policy.version } as const;
  const preview = usePolicyPreview(opened ? asked : null);
  const last = !plugin && policies.data !== undefined && policies.data.every((other) => other.id === policy.id);
  const open = useOpenRequests(opened && last);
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
  else if (policies.isError && !policies.data) {
    blocked = 'Whether this is the last policy could not be read. Close this and try again.';
  }

  let what = 'delete policy';
  if (last) {
    const count = open.data?.count ?? 0;
    what = count > 0 ? `turn approvals off and cancel ${requests(count, open.atLeast)}` : 'turn approvals off';
  }
  let consequence = 'What it covers runs at once, unless another policy holds it. Requests it holds keep waiting.';
  if (plugin) consequence = 'A plugin decides, so this policy holds nothing now.';
  if (last) consequence = `It is the last policy: no change needs a second person any more. ${cancelled(open)}`;

  return (
    <ConfirmDialog
      opened={opened}
      onClose={close}
      title={`Delete ${policy.name}?`}
      tone="danger"
      confirmLabel={held ? `Ask to ${what}` : sentence(what)}
      blocked={blocked}
      pending={change.isPending || preview.isPending || policies.isPending || (last && open.isPending)}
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
