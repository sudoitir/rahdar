import { Button, Group, Modal, Stack, Switch, Text, Textarea, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { IconLink, IconRoute, IconSend } from '@tabler/icons-react';
import { Link, useNavigate } from '@tanstack/react-router';

import type { ActionProps, DestinationTarget } from '../../kernel/actions/types.ts';
import { useResourceGate } from '../../kernel/auth/useResourceGate.ts';
import { nameOf, virtualHostOf } from '../../kernel/api/resourceId.ts';
import { clusterHref } from '../../kernel/routing/href.ts';
import { ActionMenuItem } from '../../ui/ActionMenuItem.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { isNotRouted, usePublish } from './api.ts';
import { HeaderFields, headersOf, type RoutedForm } from './HeaderFields.tsx';
import { RouteAnswer } from './RouteAnswer.tsx';
import { TestRoutingDialog } from './TestRouting.tsx';
import { RABBITMQ_EXCHANGE } from './words.ts';

const SEND: ActionVerb = { verb: 'Publish', past: 'Published', progressive: 'Publishing' };

interface PublishForm extends RoutedForm {
  body: string;
}

/** The virtual host and name of an exchange. */
const exchangeParts = (target: DestinationTarget) => ({ vhost: virtualHostOf(target.id), name: nameOf(target.id) });

/** The dialog that publishes one text message to an exchange, with the routing key that selects its queues. */
export function PublishDialog({
  clusterId,
  exchange,
  opened,
  onClose,
}: Readonly<{ clusterId: string; exchange: DestinationTarget; opened: boolean; onClose: () => void }>) {
  const send = usePublish(clusterId, exchange.id);
  const parts = exchangeParts(exchange);
  const form = useForm<PublishForm>({
    initialValues: { routingKey: '', body: '', headers: [] },
    validateInputOnBlur: true,
    validate: {
      headers: {
        k: (v) => (v.trim() ? null : 'Name the header, or remove the row.'),
      },
    },
  });
  const submit = form.onSubmit(({ routingKey, body, headers }) => {
    const key = routingKey.trim();
    send.mutate(
      {
        kind: 'TEXT',
        durable: true,
        body,
        headers: headersOf(headers),
        properties: {},
        ...(key ? { routingKey: key } : {}),
      },
      {
        onSuccess: (result) => {
          const subject = `a message to exchange "${exchange.name}"`;
          onClose();
          if ('inDoubt' in result) {
            notify.inDoubt({ action: SEND, subject, detail: result.detail });
            return;
          }
          notify.succeeded({ action: SEND, subject });
        },
        onError: (error) => {
          // Not routed stays in the dialog, beside the routing key it names, so the key can be corrected.
          if (isNotRouted(error)) return;
          notify.settle(error, {
            action: SEND,
            subject: `a message to exchange "${exchange.name}"`,
            cause: error.message,
            next: 'Check the exchange and try again.',
          });
        },
      },
    );
  }, focusFirstInvalid(form.getInputNode));
  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={`Publish to ${exchange.name}`}
      size="lg"
      closeOnEscape={!send.isPending}
      closeOnClickOutside={!send.isPending}
    >
      <form onSubmit={submit} noValidate>
        <Stack gap="sm">
          <TextInput label="Routing key" data-autofocus {...form.getInputProps('routingKey')} />
          <RouteAnswer
            clusterId={clusterId}
            message={{
              vhost: parts.vhost,
              exchange: parts.name,
              routingKey: form.values.routingKey.trim(),
              headers: headersOf(form.values.headers),
            }}
          />
          <Textarea
            label="Body"
            description="The text of the message."
            autosize
            minRows={4}
            {...form.getInputProps('body')}
          />
          {isNotRouted(send.error) ? (
            <Notice tone="danger" title="No queue received the message">
              <Text size="sm">
                {`Exchange ${exchange.name} has no binding that matches routing key "${form.values.routingKey.trim()}". Nothing was stored. `}
                <Link
                  to={`/clusters/${clusterId}/rabbitmq/bindings`}
                  search={{ vhost: parts.vhost, source: parts.name }}
                >
                  Open its bindings
                </Link>
              </Text>
            </Notice>
          ) : null}
          <HeaderFields form={form} />
          <Switch label="Persistent" checked disabled description="The message is kept on disk until it is consumed." />
          <Group justify="flex-end">
            <Button variant="default" size="xs" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" size="xs" loading={send.isPending}>
              Publish
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}

/** "Publish…" on an exchange's row. */
export function PublishToExchange({ clusterId, target, host }: Readonly<ActionProps<DestinationTarget>>) {
  const { hidden, verdict } = useResourceGate({
    clusterId,
    noun: 'destination',
    permission: 'message:send',
    label: 'Send messages',
    resource: target.snapshot,
    kind: { id: target.kind, verb: 'send' },
  });
  if (target.kind !== RABBITMQ_EXCHANGE || hidden) return null;
  return (
    <ActionMenuItem
      label="Publish…"
      icon={<IconSend size="1rem" aria-hidden />}
      verdict={verdict}
      onExplain={(v) => host.explain(v, 'publishing to this exchange')}
      onSelect={() => host.open(PublishDialog, { clusterId, exchange: target })}
    />
  );
}

/** "Bindings" on an exchange's row: the bindings that send its messages somewhere, filtered to it. */
export function ExchangeBindings({ clusterId, target }: Readonly<ActionProps<DestinationTarget>>) {
  const navigate = useNavigate();
  const { hidden, verdict } = useResourceGate({
    clusterId,
    noun: 'destination',
    permission: 'destination:read',
    label: 'Read bindings',
    resource: target.snapshot,
  });
  if (target.kind !== RABBITMQ_EXCHANGE || hidden) return null;
  const { vhost, name } = exchangeParts(target);
  const query = new URLSearchParams({ ...(vhost ? { vhost } : {}), source: name }).toString();
  return (
    <ActionMenuItem
      label="Bindings"
      icon={<IconLink size="1rem" aria-hidden />}
      verdict={verdict}
      href={clusterHref(clusterId, `rabbitmq/bindings?${query}`)}
      onSelect={() =>
        navigate({
          to: `/clusters/${clusterId}/rabbitmq/bindings`,
          search: { vhost: vhost || undefined, source: name },
        })
      }
    />
  );
}

/** "Test a routing key…" on an exchange's row: which queues a message would reach, for people who may not publish too. */
export function TestRoutingFrom({ clusterId, target, host }: Readonly<ActionProps<DestinationTarget>>) {
  const { hidden, verdict } = useResourceGate({
    clusterId,
    noun: 'destination',
    permission: 'destination:read',
    label: 'Read bindings',
    resource: target.snapshot,
  });
  if (target.kind !== RABBITMQ_EXCHANGE || hidden) return null;
  const { vhost, name } = exchangeParts(target);
  return (
    <ActionMenuItem
      label="Test a routing key…"
      icon={<IconRoute size="1rem" aria-hidden />}
      verdict={verdict}
      onExplain={(v) => host.explain(v, 'testing a routing key')}
      onSelect={() => host.open(TestRoutingDialog, { clusterId, vhost, exchange: name })}
    />
  );
}
