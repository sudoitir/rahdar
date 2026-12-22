import { useEffect, type ReactNode } from 'react';
import { Button, Group, List, Popover, Stack, Text } from '@mantine/core';

import { useAdoptBrokerConfig, type ConfigDeclarationView, type ConfigDocumentView } from './api.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Section } from '../../ui/Section.tsx';
import { formatNumber } from '../../ui/number.ts';
import { WHY_NOT_AUTOMATIC } from './words.ts';
import classes from './Configuration.module.css';

const some = (n: number, one: string, many = `${one}s`) => `${formatNumber(n)} ${n === 1 ? one : many}`;

/** How much an adoption would declare, in one line: the total, then what it is made of. */
function adoptedWords(document: ConfigDocumentView): { total: string; parts: string } {
  const { addresses, addressSettings, securitySettings, diverts } = document;
  const total = addresses.length + addressSettings.length + securitySettings.length + diverts.length;
  return {
    total: `${some(total, 'entry', 'entries')} would be declared`,
    parts: [
      some(addresses.length, 'address', 'addresses'),
      some(addressSettings.length, 'address setting'),
      some(securitySettings.length, 'security setting'),
      some(diverts.length, 'divert'),
    ].join(', '),
  };
}

/**
 * The one card of a cluster with no declaration: that there is none, what adopting the live nodes would declare, in
 * counts, and the other ways to begin. The declaration itself starts right under it.
 *
 * An operator will not press a button labelled "Adopt from cluster" without knowing whether it means four
 * entries or four hundred. The preview is read-only and costs one batched read
 * per node, the same read the drift pass makes.
 *
 * It suggests. It never adopts: the button opens the ordinary preview drawer,
 * where the counts are shown again beside the confirmation.
 */
export function AdoptionSuggestion({
  title,
  status,
  actions,
  declaration,
  onAdopt,
  canWrite,
  blockedReason,
}: Readonly<{
  title: string;
  /** When the nodes were last evaluated. */
  status?: ReactNode;
  /** What a declared cluster offers here, unavailable with its reason until something is declared. */
  actions?: ReactNode;
  declaration: ConfigDeclarationView;
  onAdopt: () => void;
  canWrite: boolean;
  blockedReason?: string;
}>) {
  const adopt = useAdoptBrokerConfig(declaration.clusterId);
  const { mutate: read } = adopt;
  const live = declaration.nodes.filter((n) => n.live).length;

  // One read on arrival. Re-reading on every render would poll the brokers.
  useEffect(() => {
    if (live > 0) read();
  }, [declaration.clusterId, live, read]);

  const result = adopt.data;
  const words = result && adoptedWords(result.document);

  return (
    <Section variant="card" title={title} description={status} actions={actions}>
      <Stack gap="sm">
        {live > 0 ? (
          <>
            <Text size="sm">
              Adopt what the {live === 1 ? 'live node runs' : `${live} live nodes run`} as revision 1, and every later
              change shows as a difference. Nothing is written to a broker.
            </Text>

            {/* The result's room is held while the nodes are read, so what is below the card does not move. */}
            <div aria-live="polite" className={classes.reading}>
              {adopt.isPending ? <LoadingState label="Reading the live nodes" blockSize="1.25rem" /> : null}
              {adopt.isError ? (
                <Stack gap="xs">
                  <ErrorState variant="inline" error={adopt.error} onRetry={() => read()} />
                  <Text size="sm">That is not the same as there being nothing to adopt.</Text>
                </Stack>
              ) : null}
              {result && words ? (
                <Stack gap="xs">
                  <Text size="sm">
                    <Text span size="sm" fw="strong">
                      {words.total}
                    </Text>
                    : {words.parts}
                  </Text>
                  {result.disagreements.length > 0 ? (
                    <>
                      <Text size="sm" fw="strong">
                        The nodes disagree on {some(result.disagreements.length, 'item')}
                      </Text>
                      <List size="sm" spacing="xs">
                        {result.disagreements.map((d) => (
                          <List.Item key={d}>{d}</List.Item>
                        ))}
                      </List>
                    </>
                  ) : null}
                </Stack>
              ) : null}
            </div>

            <Group gap="var(--as-space-control)">
              <Button size="xs" onClick={onAdopt} disabled={!canWrite}>
                Review and adopt as revision 1
              </Button>
              <Popover width="22.5rem" position="bottom-start" withArrow shadow="md">
                <Popover.Target>
                  <Button variant="subtle" size="xs">
                    Why does Rahdar not do this for me?
                  </Button>
                </Popover.Target>
                <Popover.Dropdown>
                  <Text size="sm">{WHY_NOT_AUTOMATIC}</Text>
                </Popover.Dropdown>
              </Popover>
            </Group>
            {canWrite || !blockedReason ? null : (
              <Text size="sm" c="dimmed">
                {blockedReason}
              </Text>
            )}
          </>
        ) : null}
        <Text size="sm" c="dimmed">
          {live > 0 ? 'Or import' : 'Import'} a broker.xml, or add an entry below. Static settings of broker.xml cannot
          be applied over management and are not declared.
        </Text>
      </Stack>
    </Section>
  );
}
