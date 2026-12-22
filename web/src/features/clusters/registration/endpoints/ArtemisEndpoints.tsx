import { ActionIcon, Button, Collapse, PasswordInput, Stack, Switch, Text, TextInput } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import { IconChevronRight, IconX } from '@tabler/icons-react';

import { FieldRow } from '../../../../ui/FieldRow.tsx';
import { useRevalidatePairs } from '../../../../ui/formPairs.ts';
import { ICON } from '../../../../ui/icons.ts';
import { Notice } from '../../../../ui/Notice.tsx';
import type { AdoptionPreviewView } from '../../api.ts';
import { ARTEMIS_PAIRS, newSeedRow, patternOf, rewrittenSeeds, type ArtemisFields } from '../../artemisConnection.ts';
import classes from '../../Clusters.module.css';
import { adoptionCountsWords } from '../../connectionWords.ts';

const EXAMPLE = 'https://broker-1:8161/console/jolokia';

/**
 * The Artemis endpoints: the management URLs (one is enough, Rahdar finds the rest), the management and Core
 * accounts, and the management URL pattern and TLS bundle behind a disclosure that the page opens on its own when
 * a check shows they matter.
 */
export function ArtemisEndpoints({
  form,
  advancedOpen,
  onAdvancedOpen,
}: Readonly<{
  form: UseFormReturnType<ArtemisFields>;
  advancedOpen: boolean;
  onAdvancedOpen: (open: boolean) => void;
}>) {
  useRevalidatePairs(form, ARTEMIS_PAIRS);
  const f = form.values;
  const rewritten = rewrittenSeeds(f);
  return (
    <>
      <TextInput
        label="Broker management URL"
        description={`One is enough; Rahdar finds the rest. For example: ${EXAMPLE}`}
        {...form.getInputProps('seed')}
      />
      {f.moreSeeds.map((row, i) => (
        <FieldRow key={row.key}>
          <TextInput
            label={`Another management URL (${i + 2})`}
            autoComplete="off"
            {...form.getInputProps(`moreSeeds.${i}.url`)}
          />
          <ActionIcon
            variant="subtle"
            aria-label={`Remove management URL ${i + 2}`}
            onClick={() => form.removeListItem('moreSeeds', i)}
          >
            <IconX size={ICON.md} aria-hidden />
          </ActionIcon>
        </FieldRow>
      ))}
      <Button
        variant="subtle"
        size="compact-sm"
        className={classes.startText}
        onClick={() => form.insertListItem('moreSeeds', newSeedRow())}
      >
        Add another seed
      </Button>
      {rewritten.length > 0 ? (
        <Text size="xs" c="dimmed">
          Normalised to:{' '}
          {rewritten.map((s, i) => (
            <Text key={s.original} span size="xs" className={classes.mono}>
              {i > 0 ? ', ' : ''}
              {s.url}
            </Text>
          ))}
        </Text>
      ) : null}
      <Text size="sm" fw="strong" className={classes.fieldsTitle}>
        Management account
      </Text>
      <FieldRow>
        <TextInput label="Username" autoComplete="off" {...form.getInputProps('username')} />
        <PasswordInput label="Password" autoComplete="off" {...form.getInputProps('password')} />
      </FieldRow>
      <Text size="sm" fw="strong" className={classes.fieldsTitle}>
        Core account
      </Text>
      <FieldRow>
        <TextInput
          label="Core username"
          description="Optional. Defaults to the management account."
          autoComplete="off"
          {...form.getInputProps('coreUsername')}
        />
        <PasswordInput label="Core password" autoComplete="off" {...form.getInputProps('corePassword')} />
      </FieldRow>

      <Button
        variant="subtle"
        size="compact-sm"
        className={classes.startText}
        onClick={() => onAdvancedOpen(!advancedOpen)}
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
        Advanced: management URL pattern and TLS
      </Button>
      <Collapse expanded={advancedOpen}>
        <div className={classes.form}>
          <TextInput
            label="Management URL pattern"
            description="Each node's host replaces {host}. A broker answering there is accepted only when it is that node."
            value={patternOf(f)}
            onChange={(event) => form.setFieldValue('pattern', event.currentTarget.value)}
            error={form.errors.pattern}
          />
          <TextInput
            label="TLS bundle"
            description="Optional. Name of a Spring SSL bundle for an HTTPS broker."
            {...form.getInputProps('tlsBundle')}
          />
        </div>
      </Collapse>
    </>
  );
}

/**
 * What registering can also do: save what the brokers run as the cluster's first declared revision
 * (ADR-0176). On when the nodes agree; off, with each disagreement listed, when they do not, because
 * declaring one node's value over another's is a choice for the operator to make.
 */
export function AdoptionChoice({
  adoption,
  adopt,
  onChange,
}: Readonly<{ adoption: AdoptionPreviewView; adopt: boolean; onChange: (value: boolean) => void }>) {
  const disagree = adoption.disagreements.length > 0;
  return (
    <Stack gap="xs">
      <Switch
        label="Adopt what the brokers run as the cluster's first configuration"
        description={`Declares ${adoptionCountsWords(adoption.counts)} as revision 1, so the cluster starts in sync and every later change shows as a difference from it. Nothing is written to a broker.`}
        checked={adopt}
        onChange={(event) => onChange(event.currentTarget.checked)}
      />
      {disagree ? (
        <Notice title={`The nodes disagree on ${adoption.disagreements.length} item(s)`} tone="warning">
          <Stack gap="xs">
            <Text size="sm">
              Adopting keeps the first node&apos;s value for each, so it is off until you choose it.
            </Text>
            {adoption.disagreements.map((d) => (
              <Text key={d} size="sm">
                {d}
              </Text>
            ))}
          </Stack>
        </Notice>
      ) : null}
    </Stack>
  );
}
