import type { UseFormReturnType } from '@mantine/form';

import { KafkaConnectionFields } from '../../KafkaConnectionFields.tsx';
import type { KafkaFields } from '../../kafkaConnection.ts';

/** The Kafka endpoints: bootstrap servers, security protocol, SASL account and TLS bundle. */
export function KafkaEndpoints({ form }: Readonly<{ form: UseFormReturnType<KafkaFields> }>) {
  return <KafkaConnectionFields form={form} />;
}
