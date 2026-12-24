import { useState } from 'react';
import { Button, Collapse, Pill, PasswordInput, Select, Text, Textarea, TextInput } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import { IconChevronRight } from '@tabler/icons-react';

import { FieldRow } from '../../ui/FieldRow.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { useRevalidatePairs } from '../../ui/formPairs.ts';
import { parseBootstrapServers } from './bootstrapServers.ts';
import classes from './Clusters.module.css';
import {
  KAFKA_PAIRS,
  MECHANISMS,
  OAUTH_SOURCES,
  PROTOCOLS,
  usesSasl,
  usesTls,
  type KafkaFields,
  type OauthSource,
} from './kafkaConnection.ts';
import type { SecurityProtocol } from './api.ts';
import { ICON } from '../../ui/icons.ts';
import { CertificateField } from './CertificateField.tsx';

function ProtocolNote({ protocol }: Readonly<{ protocol: SecurityProtocol }>) {
  if (protocol === 'SASL_PLAINTEXT') {
    return (
      <Notice title="The credentials travel unencrypted" tone="warning">
        SASL over plaintext sends the username and password, or the token, in the clear. You can still register the
        cluster; choose SASL over TLS if the brokers offer it.
      </Notice>
    );
  }
  if (protocol === 'PLAINTEXT') {
    return (
      <Text size="xs" c="dimmed">
        Nothing is encrypted and Rahdar does not authenticate.
      </Text>
    );
  }
  return null;
}

function registryCredentialHint(editing: boolean): string {
  if (editing) return 'Leave empty to keep the stored one. Separate from the broker SASL credential.';
  return 'Optional. Separate from the broker SASL credential, as user:password.';
}

function connectCredentialHint(editing: boolean, stored: boolean): string {
  if (editing && stored)
    return 'A credential is stored. Leave empty to keep it. Separate from the broker SASL credential.';
  return 'Optional. Separate from the broker SASL credential, as user:password.';
}

function passwordComplete(editing: boolean): 'new-password' | 'off' {
  return editing ? 'new-password' : 'off';
}

/**
 * A Kafka connection's fields, shared by registration and the connection edit: bootstrap servers shown as
 * the entries they parse to, the security protocol, the SASL mechanism and credentials only where the
 * protocol uses them, and the TLS bundle only where it encrypts. With `editing`, a stored secret is kept
 * when its field is left empty.
 */
export function KafkaConnectionFields({
  form,
  editing = false,
}: Readonly<{ form: UseFormReturnType<KafkaFields>; editing?: boolean }>) {
  const [advancedOpen, setAdvancedOpen] = useState(false);
  useRevalidatePairs(form, KAFKA_PAIRS);
  const f = form.values;
  const entries = parseBootstrapServers(f.bootstrap);
  const sasl = usesSasl(f.securityProtocol);
  const keep = editing ? 'Leave empty to keep the stored one.' : undefined;

  return (
    <div className={classes.form}>
      <Textarea
        label="Bootstrap servers"
        description="host:port, one or more. The port defaults to 9092. Rahdar finds the other brokers."
        autosize
        minRows={2}
        autoComplete="off"
        spellCheck={false}
        {...form.getInputProps('bootstrap')}
      />
      <div className={classes.serverPills}>
        {entries.length > 0 ? (
          <Pill.Group role="group" aria-label="Servers entered">
            {entries.map((e) => (
              <Pill key={e.original} className={classes.mono} data-invalid={e.problem ? '' : undefined}>
                {e.address ?? `${e.original} (refused)`}
              </Pill>
            ))}
          </Pill.Group>
        ) : null}
      </div>

      <Select
        label="Security protocol"
        data={PROTOCOLS}
        allowDeselect={false}
        {...form.getInputProps('securityProtocol')}
        onChange={(value) => {
          form.setFieldValue('securityProtocol', value as SecurityProtocol);
          if (value && !usesSasl(value as SecurityProtocol)) form.clearFieldError('saslMechanism');
        }}
      />
      <div className={classes.choiceNote}>
        <ProtocolNote protocol={f.securityProtocol} />
      </div>

      {sasl ? (
        <>
          <Select
            label="SASL mechanism"
            data={MECHANISMS}
            allowDeselect={false}
            placeholder="Choose one"
            {...form.getInputProps('saslMechanism')}
          />
          {f.saslMechanism === 'OAUTHBEARER' ? (
            <Select
              label="Sign in with"
              description={
                f.oauthSource === 'token' ? 'The connection stops when the token expires.' : 'Tokens renew themselves.'
              }
              data={OAUTH_SOURCES}
              allowDeselect={false}
              {...form.getInputProps('oauthSource')}
              onChange={(value) => {
                form.setFieldValue('oauthSource', value as OauthSource);
                form.clearFieldError('token');
                form.clearFieldError('oauthTokenUrl');
                form.clearFieldError('oauthClientId');
                form.clearFieldError('oauthClientSecret');
                form.clearFieldError('oauthExtensions');
              }}
            />
          ) : null}
          {f.saslMechanism === 'OAUTHBEARER' && f.oauthSource === 'client' ? (
            <>
              <TextInput
                label="Token endpoint"
                placeholder="https://"
                autoComplete="off"
                spellCheck={false}
                {...form.getInputProps('oauthTokenUrl')}
              />
              <FieldRow>
                <TextInput label="OAuth client id" autoComplete="off" {...form.getInputProps('oauthClientId')} />
                <PasswordInput
                  label="Client secret"
                  description={keep}
                  autoComplete={passwordComplete(editing)}
                  {...form.getInputProps('oauthClientSecret')}
                />
              </FieldRow>
              <TextInput
                label="Scope"
                description="Optional. Some providers need one."
                autoComplete="off"
                spellCheck={false}
                {...form.getInputProps('oauthScope')}
              />
              <Textarea
                label="Extensions"
                description="Optional, one name=value per line. Confluent Cloud takes logicalCluster and identityPoolId."
                autosize
                minRows={2}
                autoComplete="off"
                spellCheck={false}
                {...form.getInputProps('oauthExtensions')}
              />
            </>
          ) : null}
          {f.saslMechanism === 'OAUTHBEARER' && f.oauthSource === 'token' ? (
            <PasswordInput label="Token" description={keep} autoComplete="off" {...form.getInputProps('token')} />
          ) : null}
          {f.saslMechanism && f.saslMechanism !== 'OAUTHBEARER' ? (
            <FieldRow>
              <TextInput label="Username" autoComplete="off" {...form.getInputProps('username')} />
              <PasswordInput
                label="Password"
                description={keep}
                autoComplete={passwordComplete(editing)}
                {...form.getInputProps('password')}
              />
            </FieldRow>
          ) : null}
        </>
      ) : null}

      {usesTls(f.securityProtocol) ? (
        <>
          <CertificateField {...form.getInputProps('tlsBundle')} />
          <Text size="xs" c="dimmed" className={classes.note}>
            Host name verification is always on: a broker whose certificate does not name the address it advertises is
            refused.
          </Text>
        </>
      ) : null}

      <Select
        label="Schema registry"
        data={[
          { value: 'none', label: 'None' },
          { value: 'confluent', label: 'Confluent-compatible' },
        ]}
        allowDeselect={false}
        {...form.getInputProps('registryKind')}
        onChange={(value) => {
          form.setFieldValue('registryKind', value === 'confluent' ? 'confluent' : 'none');
          if (value !== 'confluent') {
            form.setFieldValue('registryUrl', '');
            form.clearFieldError('registryUrl');
          }
        }}
      />
      {f.registryKind === 'confluent' ? (
        <>
          <TextInput
            label="Registry URL"
            description="An http or https URL, such as https://registry:8081."
            autoComplete="off"
            spellCheck={false}
            {...form.getInputProps('registryUrl')}
          />
          <PasswordInput
            label="Registry credential"
            description={registryCredentialHint(editing)}
            autoComplete="off"
            {...form.getInputProps('registryCredentials')}
          />
        </>
      ) : null}

      <TextInput
        label="Kafka Connect URL"
        description="Optional. The REST API of a Connect worker, such as https://connect:8083."
        autoComplete="off"
        spellCheck={false}
        {...form.getInputProps('connectUrl')}
      />
      {f.connectUrl.trim() ? (
        <>
          <PasswordInput
            label="Connect credential"
            description={connectCredentialHint(editing, f.connectSecretStored)}
            autoComplete="off"
            {...form.getInputProps('connectCredentials')}
          />
          <Button
            variant="subtle"
            size="compact-sm"
            className={classes.startText}
            onClick={() => {
              form.setFieldValue('connectUrl', '');
              form.setFieldValue('connectCredentials', '');
              form.clearFieldError('connectUrl');
              form.clearFieldError('connectCredentials');
            }}
          >
            Remove the Connect endpoint
          </Button>
        </>
      ) : null}

      <Button
        variant="subtle"
        size="compact-sm"
        className={classes.startText}
        onClick={() => setAdvancedOpen((o) => !o)}
        aria-expanded={advancedOpen}
        leftSection={
          <IconChevronRight
            size={ICON.md}
            aria-hidden
            className={classes.chevron}
            data-open={advancedOpen || undefined}
          />
        }
      >
        Advanced: client id
      </Button>
      <Collapse expanded={advancedOpen}>
        <TextInput
          label="Client id"
          description="Optional. How Rahdar names itself to the brokers in their logs and quotas."
          {...form.getInputProps('clientId')}
        />
      </Collapse>
    </div>
  );
}
