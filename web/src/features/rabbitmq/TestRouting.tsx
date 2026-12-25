import { Modal, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { FieldRow } from '../../ui/FieldRow.tsx';
import { HeaderFields, headersOf, type RoutedForm } from './HeaderFields.tsx';
import { RouteAnswer } from './RouteAnswer.tsx';

interface TestForm extends RoutedForm {
  vhost: string;
  exchange: string;
}

/** Which queues a message would reach, without one being sent. */
export function TestRoutingDialog({
  clusterId,
  vhost = '',
  exchange = '',
  opened,
  onClose,
}: Readonly<{ clusterId: string; vhost?: string; exchange?: string; opened: boolean; onClose: () => void }>) {
  const form = useForm<TestForm>({ initialValues: { vhost, exchange, routingKey: '', headers: [] } });
  const { values } = form;
  const asked = values.vhost.trim() !== '' && values.exchange.trim() !== '';
  return (
    <Modal opened={opened} onClose={onClose} title="Test a routing key" size="lg">
      <Stack gap="sm">
        <FieldRow>
          <TextInput label="Virtual host" data-autofocus={!vhost || undefined} {...form.getInputProps('vhost')} />
          <TextInput
            label="Exchange"
            data-autofocus={(vhost && !exchange) || undefined}
            {...form.getInputProps('exchange')}
          />
        </FieldRow>
        <TextInput
          label="Routing key"
          data-autofocus={(vhost && exchange) || undefined}
          {...form.getInputProps('routingKey')}
        />
        {asked ? (
          <RouteAnswer
            clusterId={clusterId}
            message={{
              vhost: values.vhost.trim(),
              exchange: values.exchange.trim(),
              routingKey: values.routingKey.trim(),
              headers: headersOf(values.headers),
            }}
          />
        ) : null}
        <HeaderFields form={form} />
      </Stack>
    </Modal>
  );
}
