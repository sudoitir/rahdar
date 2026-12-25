import { Fragment } from 'react';
import { Code, Stack, Text } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';

import { useCan } from '../../kernel/auth/useCan.ts';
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
  const asked = JSON.parse(settled) as RoutingRequest;
  // Through a team's share of one exchange the bindings of the cluster stay closed.
  const read = useCan().reach('destination:read', clusterId);
  const readable = read === 'grant' || read === 'unknown';
  const routing = useRouting(clusterId, asked, readable);
  const elsewhere = asked.vhost !== message.vhost || asked.exchange !== message.exchange;
  const outdated = settled !== JSON.stringify(message) || routing.isPlaceholderData;
  const { queues = [], unknown = [], refused } = routing.data ?? {};

  let answer;
  if (!readable) {
    answer = <Text size="sm">You may not read this cluster's bindings, so the queues are not known.</Text>;
  } else if (elsewhere || (!routing.data && !routing.isError)) {
    answer = <LoadingState variant="inline" label="Finding the queues" />;
  } else if (routing.isError) {
    answer = <Text size="sm">{`Could not tell which queues get it: ${routing.error.message}`}</Text>;
  } else if (refused) {
    answer = (
      <>
        <StatusBadge tone="warning">RabbitMQ would refuse it</StatusBadge>
        <Text size="sm">{refused}</Text>
      </>
    );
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
  let heading = queues.length > 1 ? `Goes to ${formatNumber(queues.length)} queues` : 'Goes to';
  if (readable && outdated) heading = 'Checking…';
  return (
    <output className={classes.answer} aria-busy={outdated || routing.isFetching} data-outdated={outdated || undefined}>
      <Text size="xs" c="dimmed">
        {heading}
      </Text>
      <Stack gap="xs">
        {answer}
        {elsewhere
          ? null
          : unknown.map((doubt) => (
              <Text key={`${doubt.code} ${doubt.exchange}`} size="sm">
                {doubt.detail}
              </Text>
            ))}
      </Stack>
    </output>
  );
}
