import { useRef, useState } from 'react';
import { Button, CopyButton, Group, PasswordInput, Text, Textarea, TextInput } from '@mantine/core';
import { IconBrandElastic, IconChevronRight, IconTerminal2, IconWebhook, type Icon } from '@tabler/icons-react';
import { useForm, type UseFormReturnType } from '@mantine/form';
import { useBlocker, useNavigate, useParams, useSearch } from '@tanstack/react-router';

import type { ApiError } from '../../kernel/api/request.ts';
import { problemSlug } from '../../kernel/approvals/api.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { AdminPage } from '../../kernel/shell/AdminPage.tsx';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ChoiceCards } from '../../ui/ChoiceCards.tsx';
import { FieldRow } from '../../ui/FieldRow.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { heldOf } from '../../ui/held.ts';
import { KindField } from '../../ui/KindField.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import { FieldGroups, FormFoot, WithSide } from '../../ui/WithSide.tsx';
import { CHAIN, useChain } from './api.ts';
import classes from './Destinations.module.css';
import {
  FIELDS,
  KIND_ORDER,
  kindOf,
  KINDS,
  movesAway,
  needsSecret,
  newSigningKey,
  problemOf,
  refusedField,
  requestOf,
  SOURCE_TYPE,
  valuesOf,
  type Field,
  type Values,
} from './destinations.ts';
import {
  destinationPath,
  FORWARD,
  useAddDestination,
  useChangeDestination,
  useDestination,
  useDestinations,
  useNeedsSecond,
  useSendTest,
  type Destination,
  type Kind,
} from './destinationsApi.ts';
import { Missing } from './DestinationPage.tsx';
import { ChangeError, NotAllowed } from './destinationParts.tsx';
import { Setup } from './Setup.tsx';

const ADD: ActionVerb = { verb: 'Add', past: 'Added', progressive: 'Adding' };
const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };

type FieldsProps = Readonly<{ kind: Kind; form: UseFormReturnType<Values>; stored?: Destination }>;

const SECRET: Readonly<Record<string, string>> = {
  signingKey: 'Signing key',
  token: 'Token',
  apiKey: 'API key',
  password: 'Password',
};

function urlHelp(kind: Kind, stored?: Destination): string {
  if (stored?.hasPath) {
    return 'Its path is stored and not shown. Enter the whole address to change it, or end it with / to remove it. Both need the secret below again.';
  }
  if (kind === 'WEBHOOK') return 'Its path is stored like a password and not shown again.';
  return 'Of the server alone, without the path of the API.';
}

const EXAMPLES: Readonly<Partial<Record<Kind, string>>> = {
  WEBHOOK: 'https://security.example.com/audit/…',
  SPLUNK_HEC: 'https://splunk.example.com:8088',
  ELASTIC: 'https://elastic.example.com:9200',
};

/** Where it is, by the kind of tool. */
function Address({ kind, form, stored }: FieldsProps) {
  if (kind === 'SYSLOG') {
    return (
      <FieldRow>
        <TextInput label="Host" placeholder="syslog.example.com" spellCheck={false} {...form.getInputProps('host')} />
        <TextInput label="Port" inputMode="numeric" style={{ flex: '0 1 7rem' }} {...form.getInputProps('port')} />
      </FieldRow>
    );
  }
  return (
    <>
      <TextInput
        label="Address"
        description={urlHelp(kind, stored)}
        placeholder={EXAMPLES[kind]}
        inputMode="url"
        spellCheck={false}
        autoComplete="off"
        {...form.getInputProps('url')}
      />
      {kind === 'ELASTIC' ? (
        <TextInput
          label="Index or data stream"
          placeholder="audit-trail"
          spellCheck={false}
          {...form.getInputProps('index')}
        />
      ) : null}
    </>
  );
}

/** The secret of a kind that has one. What is stored is never shown: it is kept, or typed again. */
function Secret({ kind, form, stored }: FieldsProps) {
  const { values } = form;
  if (kind === 'SYSLOG') return null;
  const name = { WEBHOOK: 'signingKey', SPLUNK_HEC: 'token', ELASTIC: values.signIn }[kind];
  const needed = needsSecret(kind, values, stored);
  let description: string | undefined;
  if (stored && !needed) description = 'One is stored. Leave this empty to keep it.';
  if (stored && needed && stored.secretsSet.includes(name)) {
    description = 'Enter it again: the stored one was given for the address and certificates before this change.';
  }
  if (!stored && kind === 'WEBHOOK') description = 'The receiver needs the same one. It is not shown again.';
  return (
    <>
      {kind === 'ELASTIC' ? (
        <KindField
          label="Signs in with"
          data={[
            { value: 'apiKey', label: 'API key' },
            { value: 'password', label: 'User name and password' },
          ]}
          value={values.signIn}
          onChange={(next) => {
            form.setFieldValue('signIn', next);
            form.setFieldValue('secret', '');
            form.clearFieldError('secret');
            form.clearFieldError('username');
          }}
        />
      ) : null}
      {kind === 'ELASTIC' && values.signIn === 'password' ? (
        <TextInput label="User name" autoComplete="off" {...form.getInputProps('username')} />
      ) : null}
      <div className={classes.secret}>
        <PasswordInput
          label={SECRET[name]}
          description={description}
          placeholder={stored && !needed ? 'Stored, not shown' : undefined}
          autoComplete="new-password"
          {...form.getInputProps('secret')}
        />
        {kind === 'WEBHOOK' ? (
          <Group gap="xs">
            <Button
              variant="default"
              size="xs"
              onClick={() => {
                form.setFieldValue('secret', newSigningKey());
                form.clearFieldError('secret');
              }}
            >
              Generate a key
            </Button>
            <CopyButton value={values.secret}>
              {({ copied, copy }) => (
                <Button variant="default" size="xs" disabled={!values.secret} onClick={copy}>
                  {copied ? 'Copied' : 'Copy the key'}
                </Button>
              )}
            </CopyButton>
          </Group>
        ) : null}
      </div>
    </>
  );
}

/** What it needs to work: where it is, and what lets us in. */
function Required(props: FieldsProps) {
  return (
    <>
      <Section title="Where it is">
        <TextInput label="Name" maxLength={100} {...props.form.getInputProps('name')} />
        <Address {...props} />
      </Section>
      {props.kind === 'SYSLOG' ? null : (
        <Section title="Sign-in">
          <Secret {...props} />
        </Section>
      )}
    </>
  );
}

/** What most receivers do not need. */
function Optional({ kind, form }: FieldsProps) {
  return (
    <>
      <Section title="Trust" description="Only if no well-known authority signed its certificate.">
        <Textarea
          label="Certificate of a private authority"
          placeholder="-----BEGIN CERTIFICATE-----"
          className={classes.pem}
          autosize
          minRows={3}
          maxRows={8}
          spellCheck={false}
          {...form.getInputProps('caPem')}
        />
      </Section>
      {kind === 'SYSLOG' ? (
        <Section title="How messages look" description="Only if the receiver sorts by it.">
          <FieldRow>
            <TextInput label="Facility" placeholder="13" inputMode="numeric" {...form.getInputProps('facility')} />
            <TextInput
              label="Structured data id"
              placeholder="audit@32473"
              spellCheck={false}
              {...form.getInputProps('structuredDataId')}
            />
          </FieldRow>
          <TextInput label="Sender name" placeholder="Not set" spellCheck={false} {...form.getInputProps('hostname')} />
        </Section>
      ) : null}
      {kind === 'SPLUNK_HEC' ? (
        <Section title="How events look" description="Only if searches there need it.">
          <TextInput
            label="Source type"
            placeholder={SOURCE_TYPE}
            maxLength={100}
            spellCheck={false}
            autoComplete="off"
            {...form.getInputProps('sourceType')}
          />
        </Section>
      ) : null}
    </>
  );
}

/** Before the first one: what else begins with it. Whoever may not read the chain is told that it may be so. */
function TurnsChainOn() {
  const { can, loading } = useCan();
  const mayRead = !loading && can(CHAIN);
  const chain = useChain(mayRead);
  const destinations = useDestinations();
  if (!destinations.data || destinations.data.length > 0 || chain.data?.running || (mayRead && chain.isPending)) {
    return null;
  }
  return (
    <Text size="sm">
      {chain.data ? 'It also turns the audit chain on' : 'If the audit chain is off, it turns it on'}: a second copy of
      each record, personal data included, kept for 90 days unless the retention was changed. The chain stays on while
      there is a destination.
    </Text>
  );
}

const KIND_MARKS: Readonly<Record<Kind, { about: string; Mark: Icon }>> = {
  SYSLOG: { about: 'Any collector, RFC 5424', Mark: IconTerminal2 },
  WEBHOOK: { about: 'Signed JSON over HTTPS', Mark: IconWebhook },
  SPLUNK_HEC: { about: 'HTTP Event Collector', Mark: IconChevronRight },
  ELASTIC: { about: 'Index or data stream', Mark: IconBrandElastic },
};

const CHOICES = KIND_ORDER.map((value) => {
  const { about, Mark } = KIND_MARKS[value];
  return { value, label: KINDS[value], about, icon: <Mark size="1.5rem" stroke={1.5} /> };
});

function DestinationForm({
  kind,
  stored,
  onKind,
}: Readonly<{ kind: Kind; stored?: Destination; onKind?: (kind: Kind) => void }>) {
  const navigate = useNavigate();
  const add = useAddDestination();
  const change = useChangeDestination(stored?.id ?? '');
  const test = useSendTest();
  const second = useNeedsSecond();
  const leaving = useRef(false);
  const [refusal, setRefusal] = useState<ApiError>();
  const form = useForm<Values>({
    initialValues: valuesOf(stored),
    validateInputOnBlur: true,
    validate: (values) =>
      Object.fromEntries(
        FIELDS[kind].flatMap((field) => {
          const problem = problemOf(kind, field, values, stored);
          return problem ? [[field, problem]] : [];
        }),
      ),
  });
  const unchanged = !form.isDirty();
  const blocker = useBlocker({
    // Another kind keeps the page, and what was typed.
    shouldBlockFn: ({ current, next }) => !unchanged && !leaving.current && current.pathname !== next.pathname,
    enableBeforeUnload: () => !unchanged && !leaving.current,
    withResolver: true,
  });
  const leave = (to: string, search?: object) => {
    leaving.current = true;
    void navigate({ to, search } as never);
  };
  const back = () =>
    void navigate(
      (stored ? { to: destinationPath(stored.id) } : { to: '/admin', search: { tab: 'destinations' } }) as never,
    );
  const saving = add.isPending || change.isPending;

  const submit = form.onSubmit((values) => {
    setRefusal(undefined);
    const body = requestOf(kind, values, stored?.enabled ?? true);
    const notice = { action: stored ? SAVE : ADD, subject: `destination "${body.name}"` };
    (stored ? change : add).mutate(body, {
      onSuccess: ({ id }) => {
        notify.succeeded(notice);
        // A new one, and one that is reached or signed in to in another way, shows at once whether it works.
        if (!stored || body.secrets || movesAway(stored, values)) test.mutate(id);
        leave(destinationPath(id));
      },
      onError: (error) => {
        if (heldOf(error)) {
          notify.settle(error, {
            ...notice,
            cause: error.message,
            next: '',
            onHeld: () => (stored ? leave(destinationPath(stored.id)) : leave('/admin', { tab: 'destinations' })),
          });
          return;
        }
        const taken = problemSlug(error) === 'duplicate-audit-destination-name';
        const named = taken
          ? { field: 'name' as Field, message: 'Another destination has this name.' }
          : refusedField(kind, error.message);
        if (!named) {
          setRefusal(error);
          return;
        }
        form.setFieldError(named.field, named.message);
        form.getInputNode(named.field)?.focus();
      },
    });
  }, focusFirstInvalid(form.getInputNode));

  let label = stored ? 'Save' : 'Add and send a test';
  if (second) label = stored ? 'Save, or ask for approval' : 'Add, or ask for approval';
  return (
    <WithSide
      sideLabel="On the other side"
      side={<Setup kind={kind} index={form.values.index} sourceType={form.values.sourceType} />}
    >
      <form
        noValidate
        onSubmit={submit}
        aria-label={stored ? 'Destination' : 'New destination'}
        className={classes.fields}
      >
        {onKind ? (
          <ChoiceCards
            label="Kind"
            choices={CHOICES}
            value={kind}
            onChange={(next) => {
              form.clearErrors();
              form.setFieldValue('secret', '');
              setRefusal(undefined);
              onKind(next);
            }}
          />
        ) : null}
        <FieldGroups>
          <Required kind={kind} form={form} stored={stored} />
          {stored ? null : (
            <Section title="What it gets">
              <Text size="sm">Every audit record from now on, for whoever can read it there.</Text>
              <TurnsChainOn />
            </Section>
          )}
          <Optional kind={kind} form={form} stored={stored} />
        </FieldGroups>
        <FormFoot notice={refusal ? <ChangeError error={refusal} /> : null}>
          <Button type="submit" loading={saving}>
            {label}
          </Button>
          <Button variant="default" onClick={back}>
            Cancel
          </Button>
        </FormFoot>
      </form>
      <ConfirmDialog
        opened={blocker.status === 'blocked'}
        onClose={() => blocker.reset?.()}
        title="Leave without saving?"
        consequence="What you entered is lost."
        dismissLabel="Stay"
        confirmLabel="Leave"
        onConfirm={() => blocker.proceed?.()}
      />
    </WithSide>
  );
}

/** Adds a destination: the kind, what this side needs, and beside it what the other side needs. */
export function NewDestinationPage() {
  const search = useSearch({ strict: false }) as { kind?: string };
  const navigate = useNavigate();
  const { can, loading } = useCan();
  const kind = kindOf(search.kind) ?? 'SYSLOG';
  let body = (
    <DestinationForm
      kind={kind}
      onKind={(next) => void navigate({ to: '.', search: { kind: next }, replace: true, resetScroll: false } as never)}
    />
  );
  if (loading) body = <LoadingState label="Loading the form" blockSize="32rem" />;
  else if (!can(FORWARD)) body = <NotAllowed />;
  return (
    <AdminPage section="destinations" title="Add a destination">
      {body}
    </AdminPage>
  );
}

/** Changes a destination. Its kind stays what it is. */
export function EditDestinationPage() {
  const { destinationId } = useParams({ strict: false }) as { destinationId: string };
  const { can, loading } = useCan();
  const allowed = !loading && can(FORWARD);
  const query = useDestination(destinationId, allowed);
  // What it was when the form opened: a refresh while somebody types is no reason to begin again.
  const [opened, setOpened] = useState<Destination>();
  if (query.data && !opened) setOpened(query.data);
  return (
    <AdminPage
      section="destinations"
      title={opened ? `Edit ${opened.name}` : 'Edit destination'}
      meta={opened ? <span>{KINDS[opened.kind]}</span> : undefined}
    >
      {opened ? (
        <DestinationForm kind={opened.kind} stored={opened} />
      ) : (
        <Missing query={query} loading={loading} allowed={allowed} />
      )}
    </AdminPage>
  );
}
