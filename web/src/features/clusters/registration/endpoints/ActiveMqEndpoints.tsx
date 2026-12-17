import type { UseFormReturnType } from '@mantine/form';

import { ActiveMqConnectionFields } from '../../ActiveMqConnectionFields.tsx';
import type { ActiveMqFields } from '../../activemqConnection.ts';

/** The ActiveMQ Classic endpoints: the declared nodes, the account as a pair, the TLS bundle and the watch interval. */
export function ActiveMqEndpoints({ form }: Readonly<{ form: UseFormReturnType<ActiveMqFields> }>) {
  return <ActiveMqConnectionFields form={form} />;
}
