import { useState } from 'react';
import { Button, Group, Modal, Stack, Textarea } from '@mantine/core';
import { useForm } from '@mantine/form';
import { Link } from '@tanstack/react-router';

import type { ApiError } from '../../kernel/api/request.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { DetailHead } from '../../ui/DetailHead.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { useAnswer, useWithdraw, type RequestView } from './api.ts';
import classes from './Requests.module.css';
import { stateOf } from './state.ts';

const CLOSE: ActionVerb = { verb: 'Close', past: 'Closed', progressive: 'Closing' };
const DECLINE: ActionVerb = { verb: 'Decline', past: 'Declined', progressive: 'Declining' };
const WITHDRAW: ActionVerb = { verb: 'Withdraw', past: 'Withdrawn', progressive: 'Withdrawing' };

const failed = (action: ActionVerb, subject: string) => (error: ApiError) =>
  notify.failed({ action, subject, cause: error.message, next: 'The request is shown as it is now.' });

function DeclineDialog({ request, onClose }: Readonly<{ request: RequestView; onClose: () => void }>) {
  const answer = useAnswer(request.id);
  const form = useForm({
    initialValues: { note: '' },
    validateInputOnBlur: true,
    validate: { note: (v) => (v.trim() ? null : 'Say why, or what to use instead.') },
  });
  const submit = form.onSubmit(
    ({ note }) =>
      answer.mutate(
        { done: false, note: note.trim() },
        {
          onSuccess: () => {
            notify.succeeded({ action: DECLINE, subject: `the request for ${request.name}` });
            onClose();
          },
        },
      ),
    focusFirstInvalid(form.getInputNode),
  );
  return (
    <Modal opened onClose={onClose} title={`Decline ${request.name}`}>
      <form noValidate onSubmit={submit}>
        <Stack gap="md">
          <Textarea
            label={`Tell ${request.requestedBy} why`}
            autosize
            minRows={3}
            maxRows={8}
            maxLength={1000}
            data-autofocus
            {...form.getInputProps('note')}
          />
          <div aria-live="polite">{answer.isError ? <ErrorState error={answer.error} variant="inline" /> : null}</div>
          <Group justify="flex-end" gap="sm">
            <Button variant="default" size="xs" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" size="xs" loading={answer.isPending}>
              Decline
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}

/** The cluster's own create form, with the name filled in. */
const createAt = (r: RequestView) => ({
  to: `/clusters/${r.cluster.id}/${r.type === 'DESTINATION' ? 'destinations' : 'subscriptions'}`,
  search: { create: r.name, createKind: r.kind } as never,
});

/** One request: what is asked, and what the reader may do about it. */
export function RequestPane({ request, onClose }: Readonly<{ request: RequestView; onClose: () => void }>) {
  useDisplayZone();
  const [declining, setDeclining] = useState(false);
  const answer = useAnswer(request.id);
  const withdraw = useWithdraw(request.id);
  const subject = `the request for ${request.name}`;
  const state = stateOf(request);
  const open = request.state === 'OPEN';
  return (
    <>
      <DetailHead
        title={request.name}
        meta={`${request.kindLabel} on ${request.cluster.name}`}
        closeLabel={`Close ${request.name}`}
        onClose={onClose}
        actions={
          open ? (
            <>
              {request.mayAnswer ? (
                <>
                  <Button size="xs" component={Link} {...createAt(request)}>
                    Create it
                  </Button>
                  <Button
                    size="xs"
                    variant="default"
                    loading={answer.isPending}
                    onClick={() =>
                      answer.mutate(
                        { done: true },
                        {
                          onSuccess: () => notify.succeeded({ action: CLOSE, subject }),
                          onError: failed(CLOSE, subject),
                        },
                      )
                    }
                  >
                    Mark as created
                  </Button>
                  <Button size="xs" variant="default" onClick={() => setDeclining(true)}>
                    Decline
                  </Button>
                </>
              ) : null}
              {request.mine ? (
                <Button
                  size="xs"
                  variant="default"
                  loading={withdraw.isPending}
                  onClick={() =>
                    withdraw.mutate(undefined, {
                      onSuccess: () => notify.succeeded({ action: WITHDRAW, subject }),
                      onError: failed(WITHDRAW, subject),
                    })
                  }
                >
                  Withdraw
                </Button>
              ) : null}
            </>
          ) : undefined
        }
      />
      <div className={classes.body}>
        <p className={classes.words}>{request.reason}</p>
        <DescriptionList
          items={[
            { term: 'State', value: <StatusBadge tone={state.tone}>{state.words}</StatusBadge> },
            { term: 'Asked by', value: request.requestedBy },
            { term: 'Asked', value: absoluteLabel(request.requestedAt) },
          ]}
        />
        {request.answer ? <p className={classes.words}>{request.answer}</p> : null}
        {request.answeredAt ? (
          <p className={classes.said}>
            {state.words} by {request.answeredBy}, {absoluteLabel(request.answeredAt)}
          </p>
        ) : null}
      </div>
      {declining ? <DeclineDialog request={request} onClose={() => setDeclining(false)} /> : null}
    </>
  );
}
