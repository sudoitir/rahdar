import { useState } from 'react';
import { Button, Modal, Stack, Text, Textarea } from '@mantine/core';

import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { DialogActions } from '../../ui/DialogActions.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { heldOf } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useStartCheck, useStopPlan, useTurnOff, type Chain } from './api.ts';
import { counted, readHeads } from './checks.ts';

const TURN_OFF: ActionVerb = { verb: 'Turn off', past: 'Turned off', progressive: 'Turning off' };

/** Starts a check that also compares the chain with heads somebody saved elsewhere. */
export function CompareDialog({
  opened,
  onClose,
  onStarted,
}: Readonly<{ opened: boolean; onClose: () => void; onStarted: () => void }>) {
  const start = useStartCheck();
  const [text, setText] = useState('');
  const [problem, setProblem] = useState<string>();
  const close = () => {
    start.reset();
    setText('');
    setProblem(undefined);
    onClose();
  };
  return (
    <Modal
      opened={opened}
      onClose={close}
      title="Compare with a saved head"
      size="xl"
      closeButtonProps={{ 'aria-label': 'Close' }}
    >
      <form
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          const read = readHeads(text);
          setProblem(read.problem);
          if (read.problem) {
            event.currentTarget.querySelector('textarea')?.focus();
            return;
          }
          start.mutate(read.heads, {
            onSuccess: () => {
              close();
              onStarted();
            },
          });
        }}
      >
        <Stack gap="md">
          <Textarea
            label="Saved heads"
            description="One on each line: the number, then the hash."
            data-autofocus
            autosize
            minRows={3}
            maxRows={10}
            spellCheck={false}
            styles={{ input: { fontFamily: 'var(--mantine-font-family-monospace)' } }}
            value={text}
            error={problem}
            onChange={(event) => {
              setText(event.currentTarget.value);
              setProblem(undefined);
            }}
            onBlur={() => setProblem(text.trim() ? readHeads(text).problem : undefined)}
          />
          {start.error ? <ErrorState variant="inline" error={start.error} /> : null}
          <DialogActions>
            <Button variant="default" onClick={close}>
              Cancel
            </Button>
            <Button type="submit" loading={start.isPending}>
              Check and compare
            </Button>
          </DialogActions>
        </Stack>
      </form>
    </Modal>
  );
}

/** Turns the chain off, by holding; with an approval policy a second person decides. */
export function TurnOffDialog({
  chain,
  opened,
  onClose,
}: Readonly<{ chain: Chain; opened: boolean; onClose: () => void }>) {
  const stop = useTurnOff();
  const plan = useStopPlan(chain.switchedAt, opened);
  const waits = plan.data?.outcome === 'HOLD';
  const close = () => {
    stop.reset();
    onClose();
  };
  const notice = { action: TURN_OFF, subject: 'the audit chain' };
  let blocked: string | undefined;
  if (plan.data?.outcome === 'DENY') blocked = plan.data.reason ?? 'Turning it off would be refused now.';
  else if (plan.isError) blocked = plan.error.message;
  return (
    <ConfirmDialog
      opened={opened}
      onClose={close}
      title="Turn the audit chain off?"
      tone="danger"
      confirmLabel={waits ? 'Ask to turn the chain off' : 'Turn the chain off'}
      blocked={blocked}
      pending={stop.isPending || plan.isFetching}
      consequence={
        <Stack gap="sm">
          <Text size="sm">
            New audit records get no entry. Those that retention deletes meanwhile can never be proven.
          </Text>
          <Text size="sm">{counted(chain.headEntry - chain.firstEntry + 1, 'entry stays', 'entries stay')}.</Text>
          {waits ? <Text size="sm">A second person must approve it first. Until then the chain goes on.</Text> : null}
          {stop.error && !heldOf(stop.error) ? <ErrorState variant="inline" error={stop.error} /> : null}
        </Stack>
      }
      onConfirm={() =>
        stop.mutate(undefined, {
          onSuccess: () => {
            notify.succeeded(notice);
            close();
          },
          onError: (error) => {
            if (heldOf(error)) notify.settle(error, { ...notice, cause: error.message, next: '', onHeld: close });
          },
        })
      }
    />
  );
}
