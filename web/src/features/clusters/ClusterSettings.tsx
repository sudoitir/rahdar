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

/** When a stored secret has to be entered again, for the systems that ask for it. */
function secretWords(system: string | undefined): string {
  if (system === 'rabbitmq') return ' A changed URL, endpoint or account needs its secret again.';
  if (system === 'activemq') return ' A changed address or user needs the password again.';
  return '';
}

/** Settings section: how Rahdar connects to this cluster, checked before it is saved. */
export function ConnectionSection({ clusterId }: Readonly<{ clusterId: string }>) {
  const cluster = useCluster(clusterId);
  return (
    <>
      <Text size="sm" c="dimmed" className={classes.intro}>
        Check a change first; nothing is saved until you save it.{secretWords(cluster.data?.system.id)}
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
