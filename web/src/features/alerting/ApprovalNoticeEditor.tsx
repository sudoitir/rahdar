import { useRef } from 'react';
import { Button, Checkbox, Group, Modal, MultiSelect, Radio, Stack } from '@mantine/core';
import { useForm } from '@mantine/form';

import { ErrorState } from '../../ui/ErrorState.tsx';
import { FieldRow } from '../../ui/FieldRow.tsx';
import { heldOf } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useNames, type Names } from './approvalNoticeColumns.tsx';
import { EVENTS, URGENT, useSetRoute, type NoticeEvent, type NoticeRoute, type Told } from './approvalNotices.ts';
import classes from './ApprovalNotices.module.css';

const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };

interface Values {
  events: NoticeEvent[];
  content: NoticeRoute['content'];
  environmentIds: string[];
  clusterIds: string[];
  /** Whether the route is silent while the plugin decides. */
  aside: boolean;
}

/** What a channel is told about approval requests. The dialog is filled anew each time it is opened. */
export function ApprovalNoticeEditor({
  told,
  opened,
  onClose,
  onStop,
}: Readonly<{ told: Told | undefined; opened: boolean; onClose: () => void; onStop: () => void }>) {
  return (
    <Modal opened={opened} onClose={onClose} title={told ? `Tell ${told.channel.name}` : ''} size="lg">
      {told ? <NoticeForm told={told} onClose={onClose} onStop={onStop} /> : null}
    </Modal>
  );
}

/** What can be chosen, and what the route names already although it is gone or cannot be seen. */
const options = (known: Names['clusters'], chosen: readonly string[], nameOf: (id: string) => string) => [
  ...known,
  ...chosen.filter((id) => !known.some(({ value }) => value === id)).map((id) => ({ value: id, label: nameOf(id) })),
];

function NoticeForm({
  told: { channel, route },
  onClose,
  onStop,
}: Readonly<{ told: Told; onClose: () => void; onStop: () => void }>) {
  const names = useNames();
  const save = useSetRoute();
  const eventsRef = useRef<HTMLDivElement>(null);
  // Only a plugin that tells this channel, or seems to, is worth a question. For a new route the server looks itself.
  const plugin = route?.standsAsideFor ?? route?.alsoToldBy;
  const form = useForm<Values>({
    initialValues: {
      events: route?.events ?? [...URGENT],
      content: route?.content ?? 'SUMMARY',
      environmentIds: route?.environmentIds ?? [],
      clusterIds: route?.clusterIds ?? [],
      aside: Boolean(route?.standsAsideFor),
    },
    validate: { events: (events) => (events.length === 0 ? 'Choose at least one.' : null) },
  });
  const { values } = form;

  const submit = form.onSubmit(
    ({ aside, ...body }) => {
      const subject = `what ${channel.name} is told`;
      save.mutate(
        {
          channelId: channel.id,
          body: { ...body, ...(plugin ? { standsAsideFor: aside ? plugin : '' } : {}) },
        },
        {
          onSuccess: () => {
            notify.succeeded({ action: SAVE, subject });
            onClose();
          },
          onError: (error) => {
            if (!heldOf(error)) return;
            notify.settle(error, { action: SAVE, subject, cause: error.message, next: '', onHeld: onClose });
          },
        },
      );
    },
    () => eventsRef.current?.querySelector('input')?.focus(),
  );

  return (
    <form noValidate onSubmit={submit} aria-label={`What ${channel.name} is told`}>
      <Stack gap="lg">
        <div ref={eventsRef}>
          <Checkbox.Group label="When a request" {...form.getInputProps('events')} onBlur={undefined}>
            <div className={classes.events}>
              {EVENTS.map(({ value, label }) => (
                <Checkbox key={value} value={value} label={label} />
              ))}
            </div>
          </Checkbox.Group>
        </div>
        <Radio.Group label="How much" {...form.getInputProps('content')}>
          <Stack gap="sm" mt="xs">
            <Radio value="SUMMARY" label="What is asked, by whom, where and until when" />
            <Radio
              value="MINIMAL"
              label="Only that there is a request"
              description="Names no resource, cluster or person."
            />
          </Stack>
        </Radio.Group>
        <FieldRow>
          <MultiSelect
            label="Environments"
            description="Empty means every environment."
            searchable
            clearable
            data={options(names.environments, values.environmentIds, names.environment)}
            {...form.getInputProps('environmentIds')}
          />
          <MultiSelect
            label="Clusters"
            description="Empty means every cluster."
            searchable
            clearable
            data={options(names.clusters, values.clusterIds, names.cluster)}
            {...form.getInputProps('clusterIds')}
          />
        </FieldRow>
        {plugin ? (
          <Checkbox
            label={`Stay silent while ${plugin} decides`}
            description="It tells this channel itself."
            {...form.getInputProps('aside', { type: 'checkbox' })}
          />
        ) : null}
        {save.error && !heldOf(save.error) ? <ErrorState variant="inline" error={save.error} /> : null}
        <Group justify="space-between">
          {route ? (
            <Button variant="danger" onClick={onStop}>
              Stop telling it…
            </Button>
          ) : (
            <span />
          )}
          <Group>
            <Button variant="default" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" loading={save.isPending}>
              Save
            </Button>
          </Group>
        </Group>
      </Stack>
    </form>
  );
}
