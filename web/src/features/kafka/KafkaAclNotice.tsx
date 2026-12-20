import { useId, useState } from 'react';
import { Button, Code, Collapse, CopyButton, Group, Stack, Text } from '@mantine/core';
import { IconChevronRight } from '@tabler/icons-react';
import { Link } from '@tanstack/react-router';

import { ICON } from '../../ui/icons.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { Notice } from '../../ui/Notice.tsx';

/**
 * Kafka does not let the account Rahdar signs in with do what a page needs: an information notice, not an error, because
 * the rest of the page works and the remedy is exact. It names the access to grant, and offers the command that grants it.
 */
export function KafkaAclNotice({
  clusterId,
  what,
  needs,
  operation = 'Describe',
  resource = 'cluster',
  detail,
}: Readonly<{
  clusterId: string;
  /** What the account cannot do, as a sentence fragment: "list ACLs". */
  what: string;
  /** The access it needs, in words: "Describe on the cluster resource". */
  needs: string;
  /** The ACL operation that grants it, in the case `kafka-acls.sh` takes. */
  operation?: string;
  /** The resource it is granted on, as the flag `kafka-acls.sh` takes it: `cluster`, `topic <name>`, `group <name>`. */
  resource?: string;
  /** What Kafka itself said, when it named the access: shown under the sentence. */
  detail?: string;
}>) {
  const [opened, setOpened] = useState(false);
  const id = useId();
  const command = `kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation ${operation} --${resource}`;
  return (
    <Notice
      tone="info"
      title={`Kafka does not let this account ${what}`}
      action={
        <Link to={`/clusters/${clusterId}/settings?tab=clusters-connection`} className={linkClasses.link}>
          Connection settings
        </Link>
      }
    >
      <Stack gap="xs">
        <Text size="sm">The account Rahdar signs in with needs {needs}. Grant it, or use an account that has it.</Text>
        {detail ? (
          <Text size="xs" c="dimmed">
            Kafka said: {detail}
          </Text>
        ) : null}
        <div>
          <Button
            variant="subtle"
            size="compact-xs"
            // On the sentence's start edge, read as an inline disclosure of the notice and not as a button inside a panel.
            px={0}
            aria-expanded={opened}
            aria-controls={id}
            leftSection={
              <IconChevronRight
                size={ICON.sm}
                aria-hidden
                style={{ transform: opened ? 'rotate(90deg)' : undefined }}
              />
            }
            onClick={() => setOpened((o) => !o)}
          >
            {opened ? 'Hide the command that grants it' : 'Show the command that grants it'}
          </Button>
          <Collapse expanded={opened} id={id}>
            <Stack gap="xs">
              <Group justify="space-between" wrap="nowrap" align="flex-start">
                <Code block aria-label="Command that grants the access">
                  {command}
                </Code>
                <CopyButton value={command}>
                  {({ copied, copy }) => (
                    <Button size="compact-xs" variant="default" onClick={copy}>
                      {copied ? 'Copied' : 'Copy'}
                    </Button>
                  )}
                </CopyButton>
              </Group>
              <Text size="xs" c="dimmed">
                If your brokers map principals differently, use that principal.
              </Text>
            </Stack>
          </Collapse>
        </div>
      </Stack>
    </Notice>
  );
}
