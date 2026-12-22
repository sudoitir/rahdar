import { useEffect, useState } from 'react';
import { Button, Collapse, Fieldset, PasswordInput, Select, Text, TextInput } from '@mantine/core';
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
  topologyWords,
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
  const names = [...new Set(f.nodes.map((n) => n.name.trim()).filter(Boolean))];

  // A store link names another node, so it is checked again whenever any name or link changes: a renamed or removed node
  // leaves a message on the field that must act, and fixing the cause clears it.
  const signature = f.nodes.map((n) => `${n.name.trim()}\u0000${n.sharesStoreWith}`).join('\u0001');
  const { validateField, clearFieldError, errors } = form;
  useEffect(() => {
    f.nodes.forEach((n, i) => {
      const path = `nodes.${i}.sharesStoreWith` as never;
      if (n.sharesStoreWith || errors[path as string]) {
        if (!validateField(path).hasError) clearFieldError(path);
      }
    });
    // Only an edit of a name or a link re-checks; the errors it changes must not trigger another pass.
    // oxlint-disable-next-line react-hooks/exhaustive-deps
  }, [signature]);

  const remove = (i: number) => {
    const gone = f.nodes[i].name.trim();
    form.removeListItem('nodes', i);
    // A node that shared with the one removed has its own store again, and says nothing about it.
    f.nodes.forEach((n, j) => {
      if (j === i || !gone || n.sharesStoreWith.trim() !== gone) return;
      form.setFieldValue(`nodes.${j < i ? j : j - 1}.sharesStoreWith`, '');
    });
  };

  return (
    <div className={classes.form}>
      {f.nodes.map((row, i) => (
        <Fieldset key={row.key} legend={`Node ${i + 1}`} className={classes.node}>
          <div className={classes.form}>
            <TextInput
              label={`Node ${i + 1} name`}
              description="A label for the node, such as broker-a."
              autoComplete="off"
              {...form.getInputProps(`nodes.${i}.name`)}
            />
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
            {f.nodes.length > 1 ? (
              <Select
                label={`Node ${i + 1} message store`}
                description="Independent brokers each keep their own store. A standby shares its primary's store."
                allowDeselect={false}
                data={[
                  { value: '', label: 'Its own store' },
                  ...names
                    .filter((name) => name !== row.name.trim())
                    .map((name) => ({ value: name, label: `Shared with ${name}` })),
                ]}
                {...form.getInputProps(`nodes.${i}.sharesStoreWith`)}
              />
            ) : null}
            {/* Under the node's fields, where "Add a node" is under the list: beside the name it moved that field's
                description under its box, unlike every other field of the form. */}
            {f.nodes.length > 1 ? (
              <Button
                variant="subtle"
                size="compact-sm"
                className={classes.startText}
                leftSection={<IconX size={ICON.sm} aria-hidden />}
                onClick={() => remove(i)}
              >
                Remove node {i + 1}
              </Button>
            ) : null}
          </div>
        </Fieldset>
      ))}
      {f.nodes.length > 1 ? (
        <Text size="sm" c="dimmed" aria-live="polite">
          {topologyWords(f)}
        </Text>
      ) : null}
      <Button
        variant="subtle"
        size="compact-sm"
        className={classes.startText}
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
        className={classes.startText}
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
