import { useState } from 'react';
import { Anchor, Button, Checkbox, Code, Collapse, Group, Stack, TagsInput, Text } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';

import { useDeclareRecommended, type ConfigRecommendationView, type ConfigRecommendationsView } from './api.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { heldOf } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import { XmlBlock } from './XmlBlock.tsx';

const DECLARE: ActionVerb = { verb: 'Declare', past: 'Declared', progressive: 'Declaring' };

/**
 * What the capability probe found, as configuration the operator can declare in
 * one action (ADR-0068).
 *
 * <p>Two halves, both always shown. The appliable half becomes a revision over
 * the management API; the manual half names what still needs a `broker.xml` edit
 * and a restart, with the fragment to paste. Hiding the second half would teach
 * the operator that the gaps it covers do not exist (non-negotiable #5).
 *
 * <p>Declaring writes nothing to a broker — it saves a revision — so it takes no
 * typed confirmation. The apply that follows is the ordinary one, with the
 * ordinary canary, hazards and confirmation (ADR-0067 D8).
 */
export function RecommendedConfiguration({
  clusterId,
  recommendations,
  onDeclared,
  disabledReason,
}: Readonly<{
  /** Absent before the cluster is registered: the panel then previews and cannot declare. */
  clusterId?: string;
  recommendations: ConfigRecommendationsView;
  /** Open the review drawer on the revision this just saved; absent during registration. */
  onDeclared?: () => void;
  /** Why declaring is unavailable right now, stated rather than hidden. */
  disabledReason?: string;
}>) {
  const appliable = recommendations.recommendations.filter((r) => r.appliable);
  const manual = recommendations.recommendations.filter((r) => !r.appliable);

  const [taken, setTaken] = useState<string[]>(() => appliable.map((r) => r.capability));
  const [roles, setRoles] = useState<Record<string, string[]>>(() =>
    Object.fromEntries(
      appliable.filter((r) => r.section === 'SECURITY_SETTING' && r.match).map((r) => [r.match as string, rolesOf(r)]),
    ),
  );

  const declare = useDeclareRecommended(clusterId ?? '');

  const selected = appliable.filter((r) => taken.includes(r.capability));
  const missingRoles = selected.filter(
    (r) => r.section === 'SECURITY_SETTING' && r.match && (roles[r.match] ?? []).length === 0,
  );

  const blocked =
    disabledReason ??
    (!clusterId ? 'Register the cluster first; a declaration belongs to a registered cluster.' : undefined) ??
    (selected.length === 0 ? 'Choose at least one setting to declare.' : undefined) ??
    (missingRoles.length > 0
      ? `The security setting for ${missingRoles[0].match} would grant nobody anything. Name at least one role.`
      : undefined);

  if (appliable.length === 0 && manual.length === 0) {
    return (
      <EmptyState
        kind="empty"
        title="Nothing to recommend"
        description="Every capability this connection was assessed on is available. There is nothing Rahdar would change."
      />
    );
  }

  const declareNow = () =>
    declare.mutate(
      { capabilities: taken, roles },
      {
        onSuccess: () => {
          notify.succeeded({ action: DECLARE, subject: 'the recommended settings as a new revision' });
          onDeclared?.();
        },
        // Held, there is no revision to review yet, so the panel stays where it is.
        onError: (error) => {
          if (!heldOf(error)) return;
          notify.settle(error, {
            action: DECLARE,
            subject: 'the recommended settings',
            cause: error.message,
            next: '',
          });
        },
      },
    );

  return (
    <Stack gap="xl">
      {appliable.length > 0 ? (
        <Section
          title="Rahdar can apply these"
          description={
            recommendations.seededFrom
              ? `Each entry below is the whole setting as ${recommendations.seededFrom} runs it today, with the` +
                ' recommended keys changed. A runtime write replaces the entry rather than merging into it, so' +
                ' what is listed is exactly what the node will hold afterwards.'
              : 'No node could be read, so these entries carry only the recommended keys. Applying one would' +
                ' replace whatever else the match holds — read a node first if you can.'
          }
        >
          <Checkbox.Group value={taken} onChange={setTaken}>
            <Stack gap="md">
              {appliable.map((r) => (
                <Stack key={r.capability} gap="xs">
                  <Checkbox value={r.capability} label={r.title} />
                  <Text size="sm" c="dimmed" ml="xl">
                    {r.rationale}
                  </Text>
                  <Group gap="xs" ml="xl" wrap="wrap">
                    <Text size="sm">
                      {r.section === 'SECURITY_SETTING' ? 'security-setting' : 'address-setting'} <Code>{r.match}</Code>
                    </Text>
                    {r.keys.map((k) => (
                      <Code key={k}>{k}</Code>
                    ))}
                  </Group>

                  {r.section === 'SECURITY_SETTING' && r.match ? (
                    <TagsInput
                      ml="xl"
                      size="xs"
                      label="Roles that get these permissions"
                      description={rolesDescription(r)}
                      error={
                        taken.includes(r.capability) && (roles[r.match] ?? []).length === 0
                          ? 'At least one role, or this grants nobody anything.'
                          : undefined
                      }
                      value={roles[r.match] ?? []}
                      onChange={(next) => setRoles((prev) => ({ ...prev, [r.match as string]: next }))}
                    />
                  ) : (
                    <ValuePreview recommendation={r} ml />
                  )}

                  {r.manualSnippet ? (
                    <Text size="sm" c="dimmed" ml="xl">
                      Its verdict only reaches Rahdar once the broker-plugin below is installed too.
                    </Text>
                  ) : null}
                </Stack>
              ))}
            </Stack>
          </Checkbox.Group>

          {clusterId ? (
            <Group gap="sm" align="center">
              <Button
                size="xs"
                loading={declare.isPending}
                disabled={Boolean(blocked)}
                aria-disabled={Boolean(blocked)}
                onClick={declareNow}
              >
                Declare &amp; review the plan
              </Button>
              <Text size="sm" c="dimmed">
                {blocked ?? 'Saves a revision. Nothing reaches a broker until you confirm the plan.'}
              </Text>
            </Group>
          ) : (
            <Text size="sm" c="dimmed">
              {blocked}
            </Text>
          )}

          {declare.isError && !heldOf(declare.error) ? <ErrorState error={declare.error} onRetry={declareNow} /> : null}
        </Section>
      ) : null}

      {manual.length > 0 ? (
        <Section
          title="These still need a broker.xml edit"
          description="No management operation writes any of them, so Rahdar never will. Paste the fragment and restart the broker."
        >
          {manual.map((r) => (
            <Stack key={`${r.capability}-manual`} gap="xs">
              <Text size="sm">{r.title}</Text>
              <Text size="sm" c="dimmed">
                {r.rationale}
              </Text>
              {r.manualSnippet ? (
                <XmlBlock code={r.manualSnippet.trimEnd()} label={`broker.xml for ${r.title}`} />
              ) : null}
            </Stack>
          ))}
        </Section>
      ) : null}
    </Stack>
  );
}

/**
 * The whole entry that would be written, so a replace holds no surprises: the keys the recommendation
 * changes, and behind one disclosure the keys it writes back as they are. The broker answers in its own
 * order, which would bury the one key this is about among seventeen it is not changing.
 */
function ValuePreview({ recommendation, ml }: Readonly<{ recommendation: ConfigRecommendationView; ml?: boolean }>) {
  const [open, { toggle }] = useDisclosure(false);
  const byKey = ([a]: [string, unknown], [b]: [string, unknown]) => a.localeCompare(b);
  const entries = Object.entries(recommendation.values);
  const changed = entries.filter(([key]) => recommendation.keys.includes(key)).sort(byKey);
  const kept = entries.filter(([key]) => !recommendation.keys.includes(key)).sort(byKey);
  if (entries.length === 0) return null;
  const keptLabel = `${kept.length} key${kept.length === 1 ? '' : 's'} it keeps as they are`;
  return (
    <Stack gap="xs" ml={ml ? 'xl' : undefined}>
      {changed.map(([key, value]) => (
        <ValueLine key={key} name={key} value={value} changed />
      ))}
      {kept.length > 0 ? (
        <>
          <Anchor component="button" type="button" size="sm" onClick={toggle} aria-expanded={open}>
            {open ? `Hide the ${keptLabel}` : `Show the ${keptLabel}`}
          </Anchor>
          <Collapse expanded={open}>
            <Stack gap="xs">
              {kept.map(([key, value]) => (
                <ValueLine key={key} name={key} value={value} changed={false} />
              ))}
            </Stack>
          </Collapse>
        </>
      ) : null}
    </Stack>
  );
}

function ValueLine({ name, value, changed }: Readonly<{ name: string; value: unknown; changed: boolean }>) {
  return (
    <Group gap="xs" wrap="wrap">
      <Text size="sm" c={changed ? undefined : 'dimmed'} fw={changed ? 600 : undefined}>
        {name}
      </Text>
      <Text size="sm" ff="monospace">
        {String(value)}
      </Text>
    </Group>
  );
}

function rolesOf(r: ConfigRecommendationView): string[] {
  const all = new Set<string>();
  Object.values(r.roles).forEach((names) => names.forEach((n) => all.add(n)));
  return [...all].sort((a, b) => a.localeCompare(b));
}

/** Where the prefilled roles came from, in words, so the operator knows how far to trust them (ADR-0177). */
function rolesDescription(r: ConfigRecommendationView): string | undefined {
  const source = r.accountRolesSource;
  if (!source) return undefined;
  if (source.kind === 'BROKER_ACCOUNT') {
    const narrowed = rolesOf(r).length < r.accountRoles.length;
    return (
      `Read from Rahdar's broker account (${r.accountRoles.join(', ')}).` +
      (narrowed ? ' Narrowed to the roles the broker already names for this address.' : '')
    );
  }
  const unread = `Rahdar's account roles could not be read: ${source.reason}.`;
  return source.kind === 'SECURITY_SETTINGS'
    ? `${unread} These are the roles the broker names for this address.`
    : `${unread} The broker names no role for this address either, so there is nothing to copy. Name the one your account holds.`;
}
