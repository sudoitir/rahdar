import { Fragment } from 'react';
import { Code, Stack, Text } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';

import { LoadingState } from '../../ui/LoadingState.tsx';
import { formatNumber } from '../../ui/number.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { useRouting, type RoutedQueue, type RoutingRequest } from './api.ts';
import classes from './RouteAnswer.module.css';

/** The exchanges a message goes through to a queue, each with the binding that sends it on. */
function Way({ path }: Readonly<{ path: RoutedQueue['path'] }>) {
  return (
    <span className={classes.way}>
      {path.map((step, i) => (
        <Fragment key={step.exchange}>
          {i > 0 ? <span aria-hidden>→</span> : null}
          <span>{step.exchange}</span>
          {step.alternate ? <span>no match, alternate exchange</span> : null}
          {step.bindingKey ? <Code>{step.bindingKey}</Code> : null}
        </Fragment>
      ))}
    </span>
  );
}

/** The queues a message would reach, kept current while its key and headers are typed. Nothing is sent. */
export function RouteAnswer({ clusterId, message }: Readonly<{ clusterId: string; message: RoutingRequest }>) {
  // Typing settles first: each answer reads the virtual host's bindings from the broker.
  const [settled] = useDebouncedValue(JSON.stringify(message), 500);
  const routing = useRouting(clusterId, JSON.parse(settled) as RoutingRequest);
  const { queues = [], unknown = [] } = routing.data ?? {};

  let answer;
  if (routing.isError) {
    answer = <Text size="sm">{`Could not tell which queues get it: ${routing.error.message}`}</Text>;
  } else if (!routing.data) {
    answer = <LoadingState variant="inline" label="Finding the queues" />;
  } else if (queues.length === 0) {
    answer = (
      <StatusBadge tone="warning">
        {unknown.length > 0 ? 'Cannot tell which queues' : 'No queue would get it'}
      </StatusBadge>
    );
  } else {
    answer = (
      <ul className={classes.queues} aria-label="Queues that would get it">
        {queues.map((q) => (
          <li key={q.id}>
            <span className={classes.queue}>{q.name}</span>
            <Way path={q.path} />
          </li>
        ))}
      </ul>
    );
  }
  return (
    <output className={classes.answer} aria-busy={routing.isFetching}>
      <Text size="xs" c="dimmed">
        {queues.length > 1 ? `Goes to ${formatNumber(queues.length)} queues` : 'Goes to'}
      </Text>
      <Stack gap="xs">
        {answer}
        {unknown.map((reason) => (
          <Text key={reason} size="sm">
            {reason}
          </Text>
        ))}
      </Stack>
    </output>
  );
}
