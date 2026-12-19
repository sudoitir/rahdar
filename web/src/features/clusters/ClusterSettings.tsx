import type { ReactNode } from 'react';
import { Text } from '@mantine/core';

import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { useCluster } from './api.ts';
import { ActiveMqConnectionForm } from './ActiveMqConnectionSettings.tsx';
import { ConnectionWriteGate } from './ConnectionWriteGate.tsx';
import { ConnectionForm } from './ConnectionSettings.tsx';
import { KafkaConnectionForm } from './KafkaConnectionSettings.tsx';
import { storedKafka } from './kafkaConnection.ts';
import { RabbitMqConnectionForm } from './RabbitMqConnectionSettings.tsx';
import classes from './Clusters.module.css';

/** A section's content once the cluster has loaded; until then a frame of its size, so nothing below moves. */
function SectionBody({
  cluster,
  blockSize,
  children,
}: Readonly<{
  cluster: ReturnType<typeof useCluster>;
  /** The height of the content that replaces the frame. */
  blockSize: string;
  children: (data: NonNullable<ReturnType<typeof useCluster>['data']>) => ReactNode;
}>) {
  if (cluster.data) return <>{children(cluster.data)}</>;
  if (cluster.isError) return <ErrorState error={cluster.error} onRetry={() => void cluster.refetch()} />;
  return <LoadingState label="Loading the cluster" blockSize={blockSize} />;
}

/** What each system's connection is made of, for the section's opening line. */
function connectionWords(system: string | undefined): ReactNode {
  if (system === 'kafka') {
    return 'the bootstrap servers, the security protocol and mechanism, the credentials and the TLS bundle. A secret left empty keeps the stored one.';
  }
  if (system === 'rabbitmq') {
    return 'the management URLs, the AMQP endpoints, the account or token and the TLS bundle. A secret left empty keeps the stored one, unless the URLs, endpoints or account change.';
  }
  if (system === 'activemq') {
    return "each node's OpenWire and Jolokia addresses, the account and the TLS bundle. A password left empty keeps the stored one, unless the addresses or the user change.";
  }
  return 'the management address you gave, the pattern that gives every other node its own, and the management and Core accounts, which are stored separately.';
}

/** Settings section: how Rahdar connects to this cluster, checked before it is saved. */
export function ConnectionSection({ clusterId }: Readonly<{ clusterId: string }>) {
  const cluster = useCluster(clusterId);
  return (
    <>
      <Text size="sm" c="dimmed" mb="sm" className={classes.intro}>
        How Rahdar reaches <strong>{cluster.data?.name ?? 'this cluster'}</strong>:{' '}
        {connectionWords(cluster.data?.system.id)} Check a change first; nothing is saved until you save it.
      </Text>
      <SectionBody cluster={cluster} blockSize="24rem">
        {(data) => {
          if (!data.connection) {
            return <Text size="sm">You can see this cluster only through a team, so its connection is not shown.</Text>;
          }
          if (data.connection.kafka) {
            return <KafkaConnectionForm cluster={data} stored={storedKafka(data.connection.kafka)} />;
          }
          if (data.connection.rabbitmq) {
            return (
              <ConnectionWriteGate clusterId={data.id}>
                <RabbitMqConnectionForm cluster={data} stored={data.connection.rabbitmq} />
              </ConnectionWriteGate>
            );
          }
          if (data.connection.activemq) {
            return (
              <ConnectionWriteGate clusterId={data.id}>
                <ActiveMqConnectionForm cluster={data} stored={data.connection.activemq} />
              </ConnectionWriteGate>
            );
          }
          return (
            <ConnectionWriteGate clusterId={data.id}>
              <ConnectionForm cluster={data} connection={data.connection} />
            </ConnectionWriteGate>
          );
        }}
      </SectionBody>
    </>
  );
}
