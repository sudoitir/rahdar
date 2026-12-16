import type { UseFormReturnType } from '@mantine/form';

import { RabbitMqConnectionFields } from '../../RabbitMqConnectionFields.tsx';
import type { RabbitMqFields } from '../../rabbitmqConnection.ts';

/** The RabbitMQ endpoints: management URLs, AMQP endpoints, the credential, TLS bundle, event vhost and watch interval. */
export function RabbitMqEndpoints({ form }: Readonly<{ form: UseFormReturnType<RabbitMqFields> }>) {
  return <RabbitMqConnectionFields form={form} />;
}
