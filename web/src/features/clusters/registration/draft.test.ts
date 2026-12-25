import { describe, expect, it } from 'vitest';

import { activeMqConnection } from '../activemqConnection.ts';
import { seedsOf } from '../artemisConnection.ts';
import { kafkaConnection } from '../kafkaConnection.ts';
import { rabbitMqConnection } from '../rabbitmqConnection.ts';
import { activeMqDraft, artemisDraft, kafkaDraft, preparedHosts, rabbitMqDraft, registerSearch } from './draft.ts';

describe('what a link fills in', () => {
  it('fills in a Kafka connection as the API takes it', () => {
    const connection = {
      bootstrapServers: ['k1:9093', 'k2:9093'],
      securityProtocol: 'SASL_SSL',
      saslMechanism: 'SCRAM-SHA-512',
      credentials: { username: 'rahdar' },
      registryUrl: 'https://registry:8081',
    };
    expect(kafkaConnection(kafkaDraft({ connection }))).toMatchObject({ ...connection, registryKind: 'confluent' });
  });

  it('fills in RabbitMQ, ActiveMQ Classic and Artemis', () => {
    const rabbit = { managementUrls: ['https://r1:15671'], amqpEndpoints: ['amqps://r1:5671'], eventVhost: 'orders' };
    expect(rabbitMqConnection(rabbitMqDraft({ connection: rabbit }))).toMatchObject(rabbit);

    const node = (name: string) => ({
      name,
      openwireUrl: `tcp://${name}:61616`,
      jolokiaUrl: `http://${name}:8161/api/jolokia`,
      storeGroup: 'a',
    });
    const nodes = [node('a'), node('b')];
    expect(activeMqConnection(activeMqDraft({ connection: { nodes } })).nodes).toEqual(nodes);

    const seedUrls = ['http://a:8161/console/jolokia', 'http://b:8161/console/jolokia'];
    expect(seedsOf(artemisDraft({ connection: { seedUrls } })).urls).toEqual(seedUrls);
  });

  it('never takes a secret or a certificate from the address', () => {
    const connection = {
      credentials: { username: 'u', password: 'leak', token: 'leak', oauth: { clientId: 'c', clientSecret: 'leak' } },
      coreCredentials: { username: 'u', password: 'leak' },
      registryCredentials: 'leak',
      connectCredentials: 'leak',
      tlsBundle: 'leak',
    };
    for (const draft of [kafkaDraft, rabbitMqDraft, activeMqDraft, artemisDraft])
      expect(JSON.stringify(draft({ connection }))).not.toContain('leak');
  });

  it('drops an address that hides a second one or looks like another', () => {
    const hidden = `https://a:8161/console/jolokia${' '.repeat(100)}https://other:8161/console/jolokia`;
    const seedUrls = [hidden, 'https://a,https://other', 'https://\u0430.example', 'https://a@other', 'https://a:8161'];
    expect(seedsOf(artemisDraft({ connection: { seedUrls } })).urls).toEqual(['https://a:8161/console/jolokia']);
    expect(kafkaDraft({ connection: { registryUrl: hidden, connectUrl: hidden } })).toMatchObject({
      registryUrl: '',
      connectUrl: '',
    });
  });

  it('names every host it filled in', () => {
    const connection = {
      bootstrapServers: ['k1:9092', 'k1:9093'],
      registryUrl: 'https://registry.example.other:8081/x',
      credentials: { oauth: { tokenUrl: 'https://%6cogin.example/token' } },
      nodes: [{ openwireUrl: 'tcp://amq:61616', jolokiaUrl: 'http://console:8161/api/jolokia' }],
      managementUrlPattern: 'https://{host}.other/console',
    };
    expect(preparedHosts({ connection })).toEqual([
      'k1',
      'amq',
      'console',
      'login.example',
      'registry.example.other',
      '{host}.other',
    ]);
    expect(preparedHosts({ connection: { managementUrlPattern: 'https://{host}:8443/console' } })).toEqual([]);
  });

  it('survives an address of the wrong shape', () => {
    const search = registerSearch({ system: 'kafka', name: 2026, connection: 'x' });
    expect(search).toEqual({ system: 'kafka', name: '2026' });
    const connection = {
      bootstrapServers: 'k1',
      nodes: [null, 3],
      seedUrls: {},
      securityProtocol: 'x',
      credentials: [],
    };
    expect(kafkaDraft({ connection })).toMatchObject({ bootstrap: '', securityProtocol: 'PLAINTEXT' });
    expect(activeMqDraft({ connection }).nodes).toHaveLength(1);
    expect(artemisDraft({ connection }).seed).toBe('');
  });
});
