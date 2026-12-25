import { DescriptionList } from '../../ui/DescriptionList.tsx';
import type { ClusterDetail } from './api.ts';
import { PROTOCOLS } from './kafkaConnection.ts';

type Connection = NonNullable<ClusterDetail['connection']>;
type Fact = [term: string, value: string | string[] | null | undefined];

function factsOf(c: Connection): Fact[] {
  if (c.kafka) {
    const k = c.kafka;
    return [
      ['Bootstrap servers', k.bootstrapServers],
      ['Security protocol', PROTOCOLS.find((p) => p.value === k.securityProtocol)?.label ?? k.securityProtocol],
      ['SASL mechanism', k.saslMechanism],
      [k.oauthTokenUrl ? 'Client ID' : 'Username', k.username],
      ['Token endpoint', k.oauthTokenUrl],
      ['Scope', k.oauthScope],
      ['Extensions', Object.entries(k.oauthExtensions ?? {}).map(([name, value]) => `${name}=${value}`)],
      ['Certificate', k.tlsBundle],
      ['Schema registry', k.registryUrl],
      ['Kafka Connect', k.connectUrl],
      ['Kafka client id', k.clientId],
    ];
  }
  if (c.rabbitmq) {
    const r = c.rabbitmq;
    return [
      ['Management URLs', r.managementUrls],
      ['AMQP endpoints', r.amqpEndpoints],
      ['Username', r.tokenAuth ? 'Signs in with a token' : r.username],
      ['Certificate', r.tlsBundle],
      ['Event virtual host', r.eventVhost],
      ['Watch interval', `${r.watchIntervalSeconds} s`],
    ];
  }
  if (c.activemq) {
    const a = c.activemq;
    return [
      ...a.nodes.map((n): Fact => [n.name, [n.openwireUrl, n.jolokiaUrl]]),
      ['Username', a.username],
      ['Certificate', a.tlsBundle],
      ['Watch interval', `${a.watchIntervalSeconds} s`],
    ];
  }
  return [
    ['Management URLs', c.seedUrls],
    ['Management URL pattern', c.managementUrlPattern],
    ['Management account', c.managementUsername],
    ['Core account', c.coreUsername ?? 'The management account'],
    ['Certificate', c.tlsBundle],
  ];
}

/** The connection of a cluster that the server's clusters file declares: facts, since nothing here can change it. */
export function DeclaredConnection({ connection }: Readonly<{ connection: Connection }>) {
  const items = factsOf(connection)
    .filter(([, value]) => value && value.length > 0)
    .map(([term, value]) => ({
      term,
      value: Array.isArray(value) ? value.map((line) => <div key={line}>{line}</div>) : value,
    }));
  return <DescriptionList items={items} label="Connection" />;
}
