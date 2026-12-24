import { Stack, Text } from '@mantine/core';
import { useNavigate } from '@tanstack/react-router';

import type { ApiError } from '../../kernel/api/request.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { heldOf } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { entries, switched } from './destinations.ts';
import {
  useChangeDestination,
  useDeleteDestination,
  useNeedsSecond,
  useSkipEntry,
  type Destination,
} from './destinationsApi.ts';
import { ChangeError } from './destinationParts.tsx';

const PAUSE: ActionVerb = { verb: 'Pause', past: 'Paused', progressive: 'Pausing' };
const DELETE: ActionVerb = { verb: 'Delete', past: 'Deleted', progressive: 'Deleting' };
const LEAVE_OUT: ActionVerb = { verb: 'Leave out', past: 'Left out', progressive: 'Leaving out' };

type Props = Readonly<{ destination: Destination; opened: boolean; onClose: () => void }>;

const SECOND = 'A second person must approve it first.';

/** What every one of these dialogs says below its consequence. */
export function More({ second, error }: Readonly<{ second: boolean; error: ApiError | null }>) {
  return (
    <>
      {second ? <Text size="sm">{SECOND}</Text> : null}
      {error && !heldOf(error) ? <ChangeError error={error} /> : null}
    </>
  );
}

/** Says how it ended: done, or sent for approval. Anything else stays in the dialog. */
export function outcome(action: ActionVerb, subject: string, close: () => void, after?: () => void) {
  return {
    onSuccess: () => {
      notify.succeeded({ action, subject });
      close();
      after?.();
    },
    onError: (error: ApiError) => {
      if (heldOf(error)) notify.settle(error, { action, subject, cause: error.message, next: '', onHeld: close });
    },
  };
}

export function PauseDialog({ destination, opened, onClose }: Props) {
  const change = useChangeDestination(destination.id);
  const second = useNeedsSecond();
  const close = () => {
    change.reset();
    onClose();
  };
  return (
    <ConfirmDialog
      opened={opened}
      onClose={close}
      title={`Pause ${destination.name}?`}
      confirmLabel={second ? 'Ask to pause' : 'Pause'}
      pending={change.isPending}
      consequence={
        <Stack gap="sm">
          <Text size="sm">
            It gets nothing until you resume it. New records wait, but not for ever: this page shows when the first is
            lost.
          </Text>
          <More second={second} error={change.error} />
        </Stack>
      }
      onConfirm={() => change.mutate(switched(destination, false), outcome(PAUSE, destination.name, close))}
    />
  );
}

export function DeleteDialog({ destination, opened, onClose }: Props) {
  const navigate = useNavigate();
  const remove = useDeleteDestination(destination.id);
  const second = useNeedsSecond();
  const waiting = destination.delivery.waitingEntries;
  const close = () => {
    remove.reset();
    onClose();
  };
  return (
    <ConfirmDialog
      opened={opened}
      onClose={close}
      tone="danger"
      title={`Delete ${destination.name}?`}
      confirmLabel={second ? 'Ask to delete destination' : 'Delete destination'}
      pending={remove.isPending}
      consequence={
        <Stack gap="sm">
          <Text size="sm">
            It gets no more audit records
            {waiting > 0 ? `, and not the ${entries(waiting)} that ${waiting === 1 ? 'waits' : 'wait'}` : ''}. What it
            has stays there.
          </Text>
          <More second={second} error={remove.error} />
        </Stack>
      }
      onConfirm={() =>
        remove.mutate(
          undefined,
          outcome(
            DELETE,
            destination.name,
            close,
            () => void navigate({ to: '/admin', search: { tab: 'destinations' } } as never),
          ),
        )
      }
    />
  );
}

/** Leaves out the one entry that was refused when the dialog opened, by its number. */
export function LeaveOutDialog({ destination, entry, opened, onClose }: Props & Readonly<{ entry: number }>) {
  const skip = useSkipEntry(destination.id);
  const second = useNeedsSecond();
  const close = () => {
    skip.reset();
    onClose();
  };
  return (
    <ConfirmDialog
      opened={opened}
      onClose={close}
      tone="danger"
      title={`Leave entry ${entry} out?`}
      confirmLabel={`${second ? 'Ask to leave' : 'Leave'} entry ${entry} out`}
      pending={skip.isPending}
      consequence={
        <Stack gap="sm">
          <Text size="sm">
            {destination.name} never gets this audit record. It is told that one is missing. The record stays in the
            audit trail here.
          </Text>
          <More second={second} error={skip.error} />
        </Stack>
      }
      onConfirm={() => skip.mutate(entry, outcome(LEAVE_OUT, `entry ${entry} for ${destination.name}`, close))}
    />
  );
}
