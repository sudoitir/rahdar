import { Group, Radio, Text } from '@mantine/core';
import { useNavigate, useSearch } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { useSystems, type LoadedSystem } from './api.ts';
import classes from './Clusters.module.css';
import { versionRangeWords } from './versionRange.ts';
import type { RegisterSearch } from './registration/draft.ts';
import { RegisterClusterForm } from './registration/RegisterClusterForm.tsx';
import { useClusterKindList } from './kinds/api.ts';
import { RegisterKind } from './kinds/RegisterKind.tsx';

/** The system the address names, or the only loaded one when the address names none. */
function chosenSystem(list: LoadedSystem[], chosen: string | undefined): LoadedSystem | undefined {
  const found = list.find((system) => system.id === chosen);
  if (found) return found;
  if (!chosen && list.length === 1) return list[0];
  return undefined;
}

/**
 * Registration (`/clusters/new?system=<id>`), a page of its own outside any cluster: choose the system
 * from the drivers Rahdar loads, give its connection, check it, then name and register the cluster. The
 * chosen system is in the address, so the page can be linked to, and so can everything but the secrets.
 */
export function RegisterClusterPage() {
  const systems = useSystems();
  const prepared = useSearch({ strict: false }) as RegisterSearch;
  const chosen = prepared.system;
  const navigate = useNavigate();

  const list = systems.data ?? [];
  const kinds = useClusterKindList();
  // Those whose fields the plugin only declares: the page draws the form.
  const added = (kinds.data ?? []).filter((candidate) => candidate.registration === 'fields');
  const kind = added.find((candidate) => candidate.kind === chosen);
  // The only choice is taken without asking, and with a plugin's kind beside it there are two.
  const selected = chosen || added.length === 0 ? chosenSystem(list, chosen) : undefined;
  const selectedId = kind?.kind ?? selected?.id ?? '';

  let body;
  if (systems.isError) {
    body = <ErrorState error={systems.error} onRetry={() => void systems.refetch()} />;
  } else if (!systems.data) {
    body = <LoadingState label="Loading the broker systems" blockSize="12rem" />;
  } else if (kinds.isPending) {
    body = <LoadingState label="Loading the kinds of cluster" blockSize="12rem" />;
  } else if (list.length === 0 && added.length === 0) {
    body = (
      <EmptyState
        kind="empty"
        title="No broker system is loaded"
        description="Rahdar registers clusters through broker drivers, and this installation has none loaded."
      />
    );
  } else {
    body = (
      <>
        <Section title="System">
          <Radio.Group
            value={selectedId}
            onChange={(id) => void navigate({ to: '.', search: { system: id }, replace: true })}
            aria-label="System"
          >
            <div className={classes.systems}>
              {list.map((s) => (
                <Radio.Card key={s.id} value={s.id} className={classes.systemCard}>
                  <Group gap="xs" wrap="nowrap">
                    <Radio.Indicator checked={s.id === selected?.id} />
                    <Text size="sm" fw="medium">
                      {s.name}
                    </Text>
                  </Group>
                  <Text size="xs" c="dimmed" mt="xs">
                    {`Versions: ${versionRangeWords(s.supportedVersions)}`}
                  </Text>
                </Radio.Card>
              ))}
              {added.map((k) => (
                <Radio.Card key={k.kind} value={k.kind} className={classes.systemCard}>
                  <Group gap="xs" wrap="nowrap">
                    <Radio.Indicator checked={k.kind === selectedId} />
                    <Text size="sm" fw="medium">
                      {k.label}
                    </Text>
                  </Group>
                  <Text size="xs" c="dimmed" mt="xs">
                    {k.description ?? 'Added by a plugin'}
                  </Text>
                </Radio.Card>
              ))}
            </div>
          </Radio.Group>
        </Section>
        {kinds.isError ? (
          <Notice title="Some kinds are missing here" tone="warning">
            {`${branding.productShortName} could not read the kinds of cluster that plugins add. Reload the page to try again.`}
          </Notice>
        ) : null}
        {chosen && !selected && !kind ? (
          <Notice title="That system is not loaded" tone="warning">
            {`Neither a driver nor a running plugin offers "${chosen}". Choose one of ${[...list.map((s) => s.name), ...added.map((k) => k.label)].join(', ')}.`}
          </Notice>
        ) : null}
        {kind ? (
          <Section title={`${kind.label} connection`} key={kind.kind}>
            <RegisterKind kind={kind} />
          </Section>
        ) : null}
        {selected ? (
          <Section title={`${selected.name} connection`} key={selected.id}>
            {/* A new link while the page is open starts the form again: its fields are read once. */}
            <RegisterClusterForm key={JSON.stringify(prepared)} system={selected} prepared={prepared} />
          </Section>
        ) : null}
      </>
    );
  }

  return (
    <Page>
      <PageHeader title="Register a cluster" description="Choose the system to see what its connection needs." />
      {body}
    </Page>
  );
}
