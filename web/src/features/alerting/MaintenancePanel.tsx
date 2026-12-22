import { useMemo } from 'react';
import { Button, Select, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { useCan } from '../../kernel/auth/useCan.ts';
import { absoluteLabel, clockLabel, serverNow, useServerNow } from '../../kernel/time/time.ts';
import { AUTO, instantOfWallClock, localZone, useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import classes from './Alerting.module.css';
import { useEndMaintenance, useMaintenance, useStartMaintenance, type MaintenanceView } from './api.ts';
import { coversWords, LASTS, phaseOf, requestOf, type MaintenanceDraft } from './maintenance.ts';

const START: ActionVerb = { verb: 'Start', past: 'Started', progressive: 'Starting' };
const PLAN: ActionVerb = { verb: 'Plan', past: 'Planned', progressive: 'Planning' };
const END: ActionVerb = { verb: 'End', past: 'Ended', progressive: 'Ending' };
const SUBJECT = 'maintenance';
const EMPTY: MaintenanceDraft = { reason: '', subscriptionPattern: '', startsAt: '', lasts: '120' };
const PHASE = { open: 'Open', planned: 'Planned', ended: 'Ended' } as const;

/** Hints stand below their fields, so that the fields of the row share one line. */
const UNDER: ('label' | 'input' | 'description' | 'error')[] = ['label', 'input', 'description', 'error'];

const rowKey = (w: MaintenanceView) => w.id;

/** The zone the times are read in, by its name; the display zone may be "whatever this browser is in". */
const zoneName = (zone: string) => (zone === AUTO ? localZone() : zone);

/** Ends a window or drops a planned one: alerts are sent again, so nothing asks twice. */
function useEnd(clusterId: string) {
  const end = useEndMaintenance(clusterId);
  return {
    pendingId: end.isPending ? end.variables : undefined,
    run: (window: MaintenanceView) =>
      end.mutate(window.id, {
        onSuccess: () => notify.succeeded({ action: END, subject: SUBJECT }),
        onError: (error) =>
          notify.settle(error, {
            action: END,
            subject: SUBJECT,
            cause: error.message,
            next: 'The list shows the windows as they are now.',
          }),
      }),
  };
}

/** Above a cluster's alerts while a window is open: why nobody is told of them, until when, and the way to end it. */
export function MaintenanceNotice({ clusterId }: Readonly<{ clusterId: string }>) {
  useDisplayZone();
  const now = useServerNow(15_000);
  const windows = useMaintenance(clusterId);
  const end = useEnd(clusterId);
  const { can, loading } = useCan();
  const open = (windows.data ?? []).filter((w) => phaseOf(w, now) === 'open');
  if (open.length === 0) return null;
  const gate = permissionGate(loading || can('alert:write', clusterId), 'alert:write', { loading });
  return open.map((w) => (
    <Notice
      key={w.id}
      tone="warning"
      title={`Maintenance until ${clockLabel(w.endsAt, now).replace(/:00$/, '')}: ${w.reason}`}
    >
      {w.subscriptionPattern ? `Alerts on ${w.subscriptionPattern} are` : "This cluster's alerts are"} recorded and not
      sent.{' '}
      <PermissionGate verdict={gate} what="ending maintenance">
        <Button
          size="compact-xs"
          variant="default"
          disabled={gate.kind === 'blocked'}
          loading={end.pendingId === w.id}
          onClick={() => end.run(w)}
        >
          End now
        </Button>
      </PermissionGate>
    </Notice>
  ));
}

function StartForm({
  gate,
  starting,
  onStart,
}: Readonly<{ gate: GateVerdict; starting: boolean; onStart: (draft: MaintenanceDraft, reset: () => void) => void }>) {
  const form = useForm<MaintenanceDraft>({
    initialValues: EMPTY,
    validateInputOnBlur: true,
    validate: {
      reason: (v) => (v.trim() ? null : 'Say what the work is, for whoever wonders why no alert came.'),
      startsAt: (v) =>
        v && (instantOfWallClock(v)?.getTime() ?? 0) < serverNow() ? 'Choose a time to come, or leave it empty.' : null,
    },
  });
  const zone = useDisplayZone();
  const planned = form.values.startsAt !== '';
  const blocked = gate.kind === 'blocked';
  return (
    <form
      onSubmit={form.onSubmit((values) => onStart(values, form.reset), focusFirstInvalid(form.getInputNode))}
      className={classes.form}
    >
      <TextInput label="Reason" maxLength={500} disabled={blocked} {...form.getInputProps('reason')} />
      <Select
        label="Lasts"
        data={[...LASTS]}
        allowDeselect={false}
        disabled={blocked}
        {...form.getInputProps('lasts')}
      />
      <TextInput
        label="Starts"
        type="datetime-local"
        description={`Empty starts now. In ${zoneName(zone)}.`}
        inputWrapperOrder={UNDER}
        disabled={blocked}
        {...form.getInputProps('startsAt')}
      />
      <TextInput
        label="Subscriptions"
        description="Empty covers every alert."
        inputWrapperOrder={UNDER}
        placeholder="orders.*"
        disabled={blocked}
        {...form.getInputProps('subscriptionPattern')}
      />
      <div className={`${classes.wide} ${classes.actions}`}>
        <PermissionGate verdict={gate} what="maintenance">
          <Button type="submit" loading={starting} disabled={blocked}>
            {planned ? 'Plan maintenance' : 'Start maintenance'}
          </Button>
        </PermissionGate>
      </div>
    </form>
  );
}

/** Planned work on the cluster: what is open and to come, what was, and the form for the next one. */
export function MaintenancePanel({ clusterId }: Readonly<{ clusterId: string }>) {
  const zone = useDisplayZone();
  const now = useServerNow(15_000);
  const windows = useMaintenance(clusterId);
  const start = useStartMaintenance(clusterId);
  const end = useEnd(clusterId);
  const { can, loading } = useCan();
  const canWrite = loading || can('alert:write', clusterId);
  const gate = permissionGate(canWrite, 'alert:write', { loading });

  const submit = (draft: MaintenanceDraft, reset: () => void) => {
    const action = draft.startsAt ? PLAN : START;
    start.mutate(requestOf(draft), {
      onSuccess: () => {
        reset();
        notify.succeeded({ action, subject: SUBJECT });
      },
      onError: (error) =>
        notify.settle(error, {
          action,
          subject: SUBJECT,
          cause: error.message,
          next: 'Alerts are still sent. Check the fields and try again.',
          onHeld: reset,
        }),
    });
  };

  const columns = useMemo<Column<MaintenanceView>[]>(
    () => [
      { id: 'reason', header: 'Reason', accessor: (w) => w.reason, kind: 'text', wrap: true, priority: 'essential' },
      {
        id: 'phase',
        header: 'State',
        accessor: (w) => PHASE[phaseOf(w, now)],
        cell: (w) => (
          <StatusBadge tone={phaseOf(w, now) === 'open' ? 'warning' : 'neutral'}>{PHASE[phaseOf(w, now)]}</StatusBadge>
        ),
        kind: 'status',
        badge: true,
        priority: 'essential',
      },
      { id: 'covers', header: 'Covers', accessor: coversWords, kind: 'text', wrap: true, priority: 'high' },
      {
        id: 'starts',
        header: 'Starts',
        accessor: (w) => absoluteLabel(w.startsAt),
        description: `In ${zoneName(zone)}`,
        kind: 'time',
        priority: 'high',
      },
      { id: 'ends', header: 'Ends', accessor: (w) => absoluteLabel(w.endsAt), kind: 'time', priority: 'high' },
      { id: 'by', header: 'By', accessor: (w) => w.createdBy, kind: 'text', priority: 'low' },
      {
        id: 'actions',
        header: 'Actions',
        accessor: () => 'End now',
        cell: (w) => {
          const phase = phaseOf(w, now);
          return phase === 'ended' ? null : (
            <Button
              size="compact-xs"
              variant="default"
              disabled={!canWrite}
              loading={end.pendingId === w.id}
              onClick={() => end.run(w)}
              aria-label={`${phase === 'open' ? 'End now' : 'Drop'}: ${w.reason}`}
            >
              {phase === 'open' ? 'End now' : 'Drop'}
            </Button>
          );
        },
        kind: 'status',
        min: 11,
        priority: 'essential',
      },
    ],
    [now, zone, canWrite, end],
  );

  return (
    <div className={classes.sections}>
      <Section
        title="Start maintenance"
        description="Alerts are recorded and not sent. What still fires at the end is sent then."
      >
        <StartForm gate={gate} starting={start.isPending} onStart={submit} />
      </Section>
      <Section title="Windows">
        <DataTable
          variant="static"
          columnsMenu={false}
          label="Maintenance windows"
          storageKey="alerting.maintenance"
          columns={columns}
          data={windows.data ?? []}
          rowKey={rowKey}
          loading={windows.isPending}
          error={
            windows.isError ? <ErrorState error={windows.error} onRetry={() => void windows.refetch()} /> : undefined
          }
          empty={
            <EmptyState
              kind="empty"
              title="No maintenance"
              description="None is open or planned, and none ended this week."
            />
          }
        />
      </Section>
    </div>
  );
}
