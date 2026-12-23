import { describe, expect, it } from 'vitest';

import {
  KAFKA_EMPTY,
  kafkaConnection,
  kafkaFieldsOf,
  kafkaProblems,
  storedKafka,
  type KafkaFields,
} from './kafkaConnection.ts';

const DETAIL = {
  bootstrapServers: ['k1:9092'],
  securityProtocol: 'SASL_SSL',
  saslMechanism: 'OAUTHBEARER',
  username: 'rahdar',
  oauthTokenUrl: 'https://login.example/token',
  oauthScope: 'kafka',
};
const STORED = storedKafka(DETAIL);

const edit = (over: Partial<KafkaFields> = {}): KafkaFields => ({ ...kafkaFieldsOf(STORED), ...over });

describe('an OAuth client of a Kafka connection', () => {
  it('reads back without its secret, and an untouched edit keeps the stored one', () => {
    expect(kafkaProblems(edit(), STORED)).toEqual({});
    expect(kafkaConnection(edit()).credentials).toEqual({
      oauth: { tokenUrl: 'https://login.example/token', clientId: 'rahdar', scope: 'kafka' },
    });
  });

  it.each([
    ['the token endpoint', { oauthTokenUrl: 'https://other.example/token' }],
    ['the client', { oauthClientId: 'someone' }],
    ['a server', { bootstrap: 'k1:9092\nk9:9092' }],
  ])('asks for the secret again when %s changes', (_, over) => {
    expect(kafkaProblems(edit(over), STORED)).toEqual({
      oauthClientSecret: 'Enter the client secret again: the connection changed.',
    });
  });

  it('asks for a token when the account changes to one, and for a client when it was a token', () => {
    expect(kafkaProblems(edit({ oauthSource: 'token' }), STORED)).toEqual({ token: 'Enter the token.' });

    const token = storedKafka({ ...DETAIL, username: null, oauthTokenUrl: null, oauthScope: null });
    expect(kafkaFieldsOf(token).oauthSource).toBe('token');
    expect(kafkaProblems(kafkaFieldsOf(token), token)).toEqual({});
  });

  it('names every field a registration still needs', () => {
    const fields = {
      ...KAFKA_EMPTY,
      bootstrap: 'k1',
      securityProtocol: 'SASL_SSL',
      saslMechanism: 'OAUTHBEARER',
    } as const;
    expect(Object.keys(kafkaProblems(fields)).sort()).toEqual(['oauthClientId', 'oauthClientSecret', 'oauthTokenUrl']);
  });
});
