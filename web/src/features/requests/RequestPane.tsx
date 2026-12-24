import { useState } from 'react';
import { Button, Group, Modal, Select, Stack, Textarea } from '@mantine/core';
import { useForm } from '@mantine/form';
import { Link } from '@tanstack/react-router';

import type { ApiError } from '../../kernel/api/request.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { DetailHead } from '../../ui/DetailHead.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { useTeamRoles } from '../security/index.ts';
import { useAnswer, useGive, useWithdraw, type RequestView } from './api.ts';
import classes from './Requests.module.css';
import { stateOf } from './state.ts';

const CLOSE: ActionVerb = { verb: 'Close', past: 'Closed', progressive: 'Closing' };
const DECLINE: ActionVerb = { verb: 'Decline', past: 'Declined', progressive: 'Declining' };
const GIVE: ActionVerb = { verb: 'Give', past: 'Given', progressive: 'Giving' };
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

/** Shares the one name with the team that asked, at a team role. */
function GiveDialog({ request, onClose }: Readonly<{ request: RequestView; onClose: () => void }>) {
  const give = useGive(request.id);
  const roles = useTeamRoles();
  const team = request.team?.name ?? 'the team';
  const form = useForm({
    initialValues: { roleId: null as string | null },
    validate: { roleId: (v) => (v ? null : 'Choose what the team may do.') },
  });
  const chosen = roles.data?.roles.find((r) => r.id === form.values.roleId);
  const may = (roles.data?.permissions ?? []).filter((p) => chosen?.permissions.includes(p.action));
  const subject = `access to ${request.name}`;
  const submit = form.onSubmit(({ roleId }) => {
    if (!roleId) return;
    give.mutate(roleId, {
      onSuccess: () => {
        notify.succeeded({ action: GIVE, subject });
        onClose();
      },
      onError: (error) =>
        notify.settle(error, {
          action: GIVE,
          subject,
          cause: error.message,
          next: error.type.endsWith('/duplicate-team-share')
            ? `To change the role, remove that share in ${request.owner?.name ?? 'the owning team'}'s Shares, then give access again.`
            : 'Nothing was given. Choose another role or decline.',
          onHeld: onClose,
        }),
    });
  }, focusFirstInvalid(form.getInputNode));
  return (
    <Modal opened onClose={onClose} title={`Give ${team} access to ${request.name}`}>
      <form noValidate onSubmit={submit}>
        <Stack gap="md">
          <Select
            label="As team role"
            data={(roles.data?.roles ?? []).map((r) => ({ value: r.id, label: r.name }))}
            allowDeselect={false}
            data-autofocus
            {...form.getInputProps('roleId')}
          />
          {may.length > 0 ? (
            <ul className={classes.may} aria-label={`What ${team} may do`}>
              {may.map((p) => (
                <li key={p.action}>{p.label}</li>
              ))}
            </ul>
          ) : null}
          {roles.isError ? (
            <ErrorState error={roles.error} variant="inline" onRetry={() => void roles.refetch()} />
          ) : null}
          <Group justify="flex-end" gap="sm">
            <Button variant="default" size="xs" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" size="xs" loading={give.isPending}>
              Give access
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
  const [giving, setGiving] = useState(false);
  const givable = request.owner && request.team;
  const answer = useAnswer(request.id);
  const withdraw = useWithdraw(request.id);
  const subject = `the request for ${request.name}`;
  const state = stateOf(request);
  const open = request.state === 'OPEN';
  return (
    <>
      <DetailHead
        title={request.name}
        meta={`${request.access ? 'Access to a ' + request.kindLabel.toLowerCase() : request.kindLabel} on ${request.cluster.name}`}
        closeLabel={`Close ${request.name}`}
        onClose={onClose}
        actions={
          open ? (
            <>
              {request.mayAnswer ? (
                <>
                  {request.access ? (
                    givable ? (
                      <Button size="xs" onClick={() => setGiving(true)}>
                        Give access
                      </Button>
                    ) : null
                  ) : (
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
                    </>
                  )}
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
            ...(request.access ? [{ term: 'For team', value: request.team?.name ?? 'Deleted' }] : []),
            ...(request.access && request.mayAnswer
              ? [{ term: 'Owned by', value: request.owner?.name ?? 'No team' }]
              : []),
            { term: 'Asked', value: absoluteLabel(request.requestedAt) },
          ]}
        />
        {open && request.access && request.mayAnswer && !givable ? (
          <Notice title="Cannot be given yet" tone="warning">
            {request.team
              ? `No team owns ${request.name}. Assign it to a team first.`
              : 'The team that asked was deleted. Decline the request.'}
          </Notice>
        ) : null}
        {request.answer ? <p className={classes.words}>{request.answer}</p> : null}
        {request.answeredAt ? (
          <p className={classes.said}>
            {state.words} by {request.answeredBy}, {absoluteLabel(request.answeredAt)}
          </p>
        ) : null}
      </div>
      {giving ? <GiveDialog request={request} onClose={() => setGiving(false)} /> : null}
      {declining ? <DeclineDialog request={request} onClose={() => setDeclining(false)} /> : null}
    </>
  );
}
