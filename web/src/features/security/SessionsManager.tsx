import { useState, type ReactNode } from 'react';
import { Button, Group, Stack, Text } from '@mantine/core';

import { NotRefreshed } from '../../kernel/api/NotRefreshed.tsx';
import { unreadable } from '../../kernel/api/unreadable.ts';
import { useLogout } from '../../kernel/auth/api.ts';
import { useServerNow } from '../../kernel/time/time.ts';
import { useEndOtherSessions, useEndSession, useSessions, type AccountSessionView } from './api.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable } from '../../ui/table/index.ts';
import classes from './Security.module.css';
import { describeSession, sessionColumns } from './sessionColumns.tsx';

interface Outcome {
  text: string;
  failed: boolean;
}

/** The list's header and four whole rows: it holds this height for any number of sessions and scrolls past it, never
    cutting a row in half, and its cut edge fades. */
const LIST_ROWS = 4;
/** What the table's frame adds to its rows: its row of controls and the space under it. Under the account page's heading
    the controls stand in the heading, and the frame is its rows alone. */
const TABLE_TOOLBAR = 'calc(var(--as-control-h) + var(--as-space-controls))';
const listBlock = (admin: boolean) => `calc(var(--as-row-h) * ${LIST_ROWS + 1} + ${admin ? TABLE_TOOLBAR : '0rem'})`;
/** How far the Columns control the list brings into the account page's heading stands out under the heading's line. */
const CONTROL_UNDER_HEADING = '(var(--as-control-h) - var(--mantine-h2-font-size) * var(--mantine-h2-line-height)) / 2';
/** The list and the row under it, a control high, and the gap between them. */
const frameBlock = (admin: boolean) =>
  `calc(${listBlock(admin)} + var(--as-control-h) + var(--as-space-controls) + ${admin ? '0rem' : CONTROL_UNDER_HEADING})`;

/** Ending sessions, one or every other, and saying how it went. */
function useSessionEnding(userId: string | undefined) {
  const admin = userId !== undefined;
  const end = useEndSession(userId);
  const endOthers = useEndOtherSessions(userId);
  const logout = useLogout();
  const [outcome, setOutcome] = useState<Outcome | null>(null);

  function endOne(s: AccountSessionView) {
    setOutcome(null);
    const label = describeSession(s);
    if (s.current) {
      logout.mutate(undefined, {
        onSuccess: () => globalThis.location.assign('/login'),
        onError: (e) => setOutcome({ text: `Could not sign you out. ${e.message} Try again.`, failed: true }),
      });
      return;
    }
    end.mutate(s.handle, {
      onSuccess: () => setOutcome({ text: `${admin ? 'Ended' : 'Signed out'} ${label}.`, failed: false }),
      onError: (e) =>
        setOutcome(
          e.status === 404
            ? { text: `${label} had already ended.`, failed: false }
            : { text: `Could not end ${label}. ${failureAdvice(e.status, e.message)}`, failed: true },
        ),
    });
  }

  function endAllOthers() {
    setOutcome(null);
    endOthers.mutate(undefined, {
      onSuccess: ({ ended }) => {
        const noun = `${admin ? '' : 'other '}session${ended === 1 ? '' : 's'}`;
        const done = admin ? 'Ended' : 'Signed out';
        setOutcome({
          text: ended === 0 ? `There were no ${noun} to end.` : `${done} ${ended} ${noun}.`,
          failed: false,
        });
      },
      onError: (e) =>
        setOutcome({ text: `Could not end the sessions. ${failureAdvice(e.status, e.message)}`, failed: true }),
    });
  }

  return {
    outcome,
    busy: end.isPending || endOthers.isPending || logout.isPending,
    endingAll: endOthers.isPending,
    isEnding: (s: AccountSessionView) =>
      (end.isPending && end.variables === s.handle) || (s.current && logout.isPending),
    endOne,
    endAllOthers,
  };
}

/**
 * The signed-in sessions of the caller, or of the user `userId` names when an administrator looks
 * (ADR-0145), each ended with one action. The caller's own current session is marked in words and
 * ends by signing out, wherever it is listed. Every outcome is announced, and a failure says why and
 * what to do.
 */
export function SessionsManager({ userId, note }: Readonly<{ userId?: string; note?: ReactNode }>) {
  const admin = userId !== undefined;
  const sessions = useSessions(userId);
  const ending = useSessionEnding(userId);

  // The frame, and the failure that can replace it, hold the height of the list and its button, so nothing
  // below moves when either arrives.
  if (sessions.isPending) return <LoadingState label="Loading sessions" blockSize={frameBlock(admin)} />;
  if (!sessions.data || unreadable(sessions)) {
    return <ErrorState error={sessions.error} onRetry={() => void sessions.refetch()} blockSize={frameBlock(admin)} />;
  }

  const list = sessions.data;
  const others = list.filter((s) => !s.current).length;
  return (
    <Stack gap="var(--as-space-controls)">
      <NotRefreshed query={sessions} />
      <SessionRows list={list} admin={admin} ending={ending} note={note} />

      <EndOthers others={others} admin={admin} ending={ending} />

      <Status ending={ending} admin={admin} />
    </Stack>
  );
}

function EndOthers({
  others,
  admin,
  ending,
}: Readonly<{ others: number; admin: boolean; ending: ReturnType<typeof useSessionEnding> }>) {
  return (
    <Group gap="var(--as-space-title)" wrap="nowrap">
      <Button
        variant="default"
        className={classes.whole}
        loading={ending.endingAll}
        disabled={ending.busy || others === 0}
        onClick={ending.endAllOthers}
      >
        {admin ? 'End all sessions' : 'Sign out all other sessions'}
        {others > 0 ? ` (${others})` : ''}
      </Button>
      {others === 0 ? (
        <Text size="xs" c="dimmed" className={classes.beside}>
          {admin ? 'This user has no other sessions.' : 'You are not signed in anywhere else.'}
        </Text>
      ) : null}
      {admin ? null : (
        <Text size="xs" c="dimmed" className={classes.beside}>
          A session ends by itself when idle, or at its maximum age.
        </Text>
      )}
    </Group>
  );
}

function Status({ ending, admin }: Readonly<{ ending: ReturnType<typeof useSessionEnding>; admin: boolean }>) {
  return (
    <div aria-live="polite" className={classes.live}>
      {ending.busy ? (
        <Text size="sm" c="dimmed">
          {admin ? 'Ending' : 'Signing out of'} the session{ending.endingAll ? 's' : ''}…
        </Text>
      ) : null}
      {!ending.busy && ending.outcome ? (
        <Group gap="xs" wrap="nowrap" align="flex-start">
          {ending.outcome.failed ? <StatusBadge tone="danger">Failed</StatusBadge> : null}
          <Text size="sm" c={ending.outcome.failed ? undefined : 'dimmed'}>
            {ending.outcome.text}
          </Text>
        </Group>
      ) : null}
    </div>
  );
}

function SessionRows({
  list,
  admin,
  ending,
  note,
}: Readonly<{
  list: AccountSessionView[];
  admin: boolean;
  ending: ReturnType<typeof useSessionEnding>;
  note: ReactNode;
}>) {
  const now = useServerNow(30_000);
  const { busy, isEnding, endOne } = ending;
  const columns = sessionColumns({ admin, now, busy, isEnding, endOne });
  if (list.length === 0) {
    return (
      <EmptyState
        kind="empty"
        title={admin ? 'This user is not signed in anywhere' : 'No sessions are listed'}
        description={
          admin
            ? 'A session is listed here from the moment they sign in.'
            : 'A session is listed here from the moment you sign in.'
        }
      />
    );
  }
  return (
    <div className={classes.sessionList} style={{ minBlockSize: listBlock(admin) }}>
      <DataTable
        label={admin ? 'Sessions of this user' : 'Your sessions'}
        height={{ maxRows: LIST_ROWS }}
        storageKey="security.sessions"
        columns={columns}
        data={list}
        rowKey={(s) => s.handle}
        empty={null}
        toolbar={{ start: note }}
      />
    </div>
  );
}

/** What went wrong and what to do about it, by cause. */
function failureAdvice(status: number, message: string): string {
  if (status === 403) return 'You need the user:admin permission for this. Ask an administrator.';
  return `${message} Try again.`;
}
