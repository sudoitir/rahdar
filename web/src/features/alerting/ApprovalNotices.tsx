import { useState } from 'react';
import { Button, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { DataTable } from '../../ui/table/index.ts';
import { useNotificationChannels } from './api.ts';
import { toldRows, unheard, useDeleteRoute, useNoticeRoutes, type NoticeRoute, type Told } from './approvalNotices.ts';
import { noticeColumns, useNames } from './approvalNoticeColumns.tsx';
import { ApprovalNoticeEditor } from './ApprovalNoticeEditor.tsx';
import classes from './ApprovalNotices.module.css';

const STOP: ActionVerb = { verb: 'Stop', past: 'Stopped', progressive: 'Stopping' };

/** What goes unheard, before the table that would have to be read to find out. */
function Unheard({ routes }: Readonly<{ routes: readonly NoticeRoute[] }>) {
  const what = unheard(routes);
  return (
    <>
      {what === 'every' ? (
        <Notice tone="warning" title="No channel hears that a request waits">
          Approvers see it only in the inbox. Choose “Waits for a decision” for a channel.
        </Notice>
      ) : null}
      {what === 'installation' ? (
        <Notice tone="warning" title="Some requests reach no channel">
          Changes of the whole installation, such as roles, need a channel without environments or clusters.
        </Notice>
      ) : null}
      {routes.some((route) => route.linked === false) ? (
        <Notice tone="warning" title="Messages have no link to the request">
          Set RAHDAR_PUBLIC_URL to the address people open.
        </Notice>
      ) : null}
    </>
  );
}

/** Settings, Approval notices: what each notification channel is told about approval requests. */
export function ApprovalNotices() {
  const { can, loading } = useCan();
  const canWrite = loading || can('alert:write');
  const channels = useNotificationChannels();
  const routes = useNoticeRoutes();
  const names = useNames();
  // Each dialog keeps what it was about while it fades out.
  const [editing, setEditing] = useState<Told>();
  const [editOpen, setEditOpen] = useState(false);
  const [stopping, setStopping] = useState<Told>();
  const [stopOpen, setStopOpen] = useState(false);

  if (!loading && !can('alert:read')) {
    return (
      <Notice tone="neutral" title="You cannot see the channels">
        It needs the alert:read permission. An administrator can grant it to one of your roles.
      </Notice>
    );
  }

  const failed = channels.isError ? channels : routes.isError ? routes : undefined;
  const list = routes.data ?? [];
  const some = (channels.data?.length ?? 0) > 0;

  return (
    <div className={classes.page}>
      {canWrite ? null : <Text size="sm">Changing what a channel is told needs the alert:write permission.</Text>}
      {routes.data && list.length === 0 && some ? (
        <Text size="sm">No channel is told about approval requests. Approvers see them in the inbox.</Text>
      ) : null}
      <Unheard routes={list} />
      <DataTable
        variant="static"
        label="What channels are told about approval requests"
        columnsMenu={false}
        stickyHeader={false}
        columns={noticeColumns(names, {
          canWrite,
          onEdit: (row) => {
            setEditing(row);
            setEditOpen(true);
          },
        })}
        data={channels.data && routes.data ? toldRows(channels.data, routes.data) : []}
        rowKey={({ channel }) => channel.id}
        loading={channels.isPending || routes.isPending}
        error={failed ? <ErrorState error={failed.error} onRetry={() => void failed.refetch()} /> : undefined}
        empty={
          <EmptyState
            kind="empty"
            title="There is no notification channel"
            description="Add one first, then choose what it is told."
            action={
              <Button component={Link} to="/settings" search={{ tab: 'alerting-channels' } as never} variant="default">
                Open notification channels
              </Button>
            }
          />
        }
      />
      <ApprovalNoticeEditor
        told={editing}
        opened={editOpen}
        onClose={() => setEditOpen(false)}
        onStop={() => {
          setEditOpen(false);
          setStopping(editing);
          setStopOpen(true);
        }}
      />
      <StopTelling told={stopping} opened={stopOpen} onClose={() => setStopOpen(false)} />
    </div>
  );
}

function StopTelling({
  told,
  opened,
  onClose,
}: Readonly<{ told: Told | undefined; opened: boolean; onClose: () => void }>) {
  const remove = useDeleteRoute();
  if (!told) return null;
  const { id, name } = told.channel;
  const subject = `telling ${name} about approval requests`;
  return (
    <ConfirmDialog
      opened={opened}
      onClose={onClose}
      title={`Stop telling ${name}?`}
      tone="danger"
      confirmLabel={`Stop telling ${name}`}
      pending={remove.isPending}
      consequence={
        <Text size="sm">
          It hears nothing about approval requests any more. The channel stays, and so do its alerts.
        </Text>
      }
      onConfirm={() =>
        remove.mutate(id, {
          onSuccess: () => {
            notify.succeeded({ action: STOP, subject });
            onClose();
          },
          onError: (error) =>
            notify.settle(error, {
              action: STOP,
              subject,
              cause: error.message,
              next: 'It is still told. Try again.',
              onHeld: onClose,
            }),
        })
      }
    />
  );
}
