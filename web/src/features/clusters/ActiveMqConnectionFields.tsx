import { useState } from 'react';
import { ActionIcon, Button, Collapse, Fieldset, PasswordInput, Text, TextInput } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import { IconChevronRight, IconX } from '@tabler/icons-react';

import { FieldRow } from '../../ui/FieldRow.tsx';
import { useRevalidatePairs } from '../../ui/formPairs.ts';
import { ICON } from '../../ui/icons.ts';
import { Notice } from '../../ui/Notice.tsx';
import {
  ACTIVEMQ_PAIRS,
  DEFAULT_WATCH_SECONDS,
  MAX_NODES,
  nodeRow,
  sendsPlaintext,
  usesTls,
  type ActiveMqFields,
} from './activemqConnection.ts';
import classes from './Clusters.module.css';

/**
 * An ActiveMQ Classic connection's fields, shared by registration and the connection edit: the declared nodes,
 * each with a name, an OpenWire URL and a Jolokia URL (every node is asked which one serves), the account as a
 * pair, the TLS bundle only where an address is encrypted, and the watch interval behind a disclosure. With
 * `editing`, a stored password is kept when its field is left empty.
 */
export function ActiveMqConnectionFields({
  form,
  editing = false,
}: Readonly<{ form: UseFormReturnType<ActiveMqFields>; editing?: boolean }>) {
  const [advancedOpen, setAdvancedOpen] = useState(false);
  useRevalidatePairs(form, ACTIVEMQ_PAIRS);
  const f = form.values;
  const atMost = f.nodes.length >= MAX_NODES;
  // A message on a field inside the disclosure opens it, so a refused press is never answered by a hidden field.
  const open = advancedOpen || Boolean(form.errors.watchIntervalSeconds);

  return (
    <div className={classes.form}>
      {f.nodes.map((row, i) => (
        <Fieldset key={row.key} legend={`Node ${i + 1}`}>
          <div className={classes.form}>
            <FieldRow>
              <TextInput
                label={`Node ${i + 1} name`}
                description="A label for the node, such as broker-a."
                autoComplete="off"
                {...form.getInputProps(`nodes.${i}.name`)}
              />
              {f.nodes.length > 1 ? (
                <ActionIcon
                  variant="subtle"
                  aria-label={`Remove node ${i + 1}`}
                  onClick={() => form.removeListItem('nodes', i)}
                >
                  <IconX size={ICON.md} aria-hidden />
                </ActionIcon>
              ) : null}
            </FieldRow>
            <TextInput
              label={`Node ${i + 1} OpenWire URL`}
              description="tcp:// or ssl://, the address clients connect to."
              autoComplete="off"
              spellCheck={false}
              {...form.getInputProps(`nodes.${i}.openwireUrl`)}
            />
            <TextInput
              label={`Node ${i + 1} Jolokia URL`}
              description="http(s)://, the management address. Every node is asked which one serves."
              autoComplete="off"
              spellCheck={false}
              {...form.getInputProps(`nodes.${i}.jolokiaUrl`)}
            />
          </div>
        </Fieldset>
      ))}
      <Button
        variant="subtle"
        size="compact-sm"
        className={classes.start}
        disabled={atMost}
        onClick={() => form.insertListItem('nodes', nodeRow())}
      >
        Add a node
      </Button>
      {atMost ? (
        <Text size="xs" c="dimmed">
          {`A cluster holds at most ${MAX_NODES} nodes.`}
        </Text>
      ) : null}

      <FieldRow>
        <TextInput label="User name" autoComplete="off" {...form.getInputProps('username')} />
        <PasswordInput
          label="Password"
          description={editing ? 'Leave empty to keep the stored one.' : undefined}
          autoComplete={editing ? 'new-password' : 'off'}
          {...form.getInputProps('password')}
        />
      </FieldRow>
      {sendsPlaintext(f) ? (
        <Notice title="The credentials travel unencrypted" tone="warning">
          A tcp or http address sends the account in the clear. You can still register the cluster; use ssl and https if
          the broker offers them.
        </Notice>
      ) : null}

      {usesTls(f) ? (
        <>
          <TextInput
            label="TLS bundle"
            description="Optional. Name of a Spring SSL bundle holding the trust store and a client certificate."
            {...form.getInputProps('tlsBundle')}
          />
          <Text size="xs" c="dimmed">
            Host name verification is always on: a node whose certificate does not name the address it is reached at is
            refused.
          </Text>
        </>
      ) : null}

      <Button
        variant="subtle"
        size="compact-sm"
        className={classes.start}
        onClick={() => setAdvancedOpen((o) => !o)}
        aria-expanded={open}
        leftSection={
          <IconChevronRight size={ICON.md} aria-hidden className={classes.chevron} data-open={open || undefined} />
        }
      >
        Advanced: watch interval
      </Button>
      <Collapse expanded={open}>
        <TextInput
          label="Watch interval (seconds)"
          description={`Optional. How often Rahdar reads the cluster. Defaults to ${DEFAULT_WATCH_SECONDS}.`}
          placeholder={String(DEFAULT_WATCH_SECONDS)}
          inputMode="numeric"
          {...form.getInputProps('watchIntervalSeconds')}
        />
      </Collapse>
    </div>
  );
}
