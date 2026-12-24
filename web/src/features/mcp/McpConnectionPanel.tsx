import { Button, Code, CopyButton, Stack, Text, TextInput } from '@mantine/core';
import { CodeHighlight } from '@mantine/code-highlight';
import { IconCopy } from '@tabler/icons-react';

import { FieldRow } from '../../ui/FieldRow.tsx';
import { notify } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import classes from './McpConnectionPanel.module.css';

const COPY = { verb: 'Copy', past: 'Copied', progressive: 'Copying' } as const;

/**
 * How to point an MCP client at this instance (ADR-0045, ADR-0046).
 *
 * <p>The key placeholder is deliberate. A key's value exists exactly once, at the
 * moment it is minted; this panel is reachable at any time and could only ever
 * print a stale or fabricated one. Showing `<your-api-key>` is honest, and it
 * keeps a screenshot of this page from being a credential.
 */
export function McpConnectionPanel() {
  const endpoint = `${globalThis.location.origin}/mcp`;
  const config = JSON.stringify(
    {
      mcpServers: {
        rahdar: {
          // Clients reject an entry that gives a url without saying how to speak
          // to it. Rahdar's endpoint is streamable HTTP.
          type: 'http',
          url: endpoint,
          headers: { Authorization: 'Bearer <your-api-key>' },
        },
      },
    },
    null,
    2,
  );

  return (
    <Stack gap="md">
      <Text size="sm" c="dimmed">
        Let an assistant read your clusters and run guarded operations over the Model Context Protocol, within the
        key&apos;s permissions.
      </Text>

      <FieldRow>
        <TextInput className={classes.endpoint} label="Endpoint" value={endpoint} readOnly />
        <CopyButton value={endpoint}>
          {({ copy }) => (
            <Button
              variant="default"
              leftSection={<IconCopy size="1rem" aria-hidden />}
              onClick={() => {
                copy();
                notify.succeeded({ action: COPY, subject: 'the endpoint' });
              }}
            >
              Copy endpoint
            </Button>
          )}
        </CopyButton>
      </FieldRow>

      <Section title="Client configuration" headingLevel={3}>
        <CodeHighlight code={config} language="json" />
      </Section>

      <Text size="xs" c="dimmed">
        Replace <Code>&lt;your-api-key&gt;</Code> with a key created above. Changes are dry runs by default, and
        destructive ones need an explicit confirmation.
      </Text>
    </Stack>
  );
}
