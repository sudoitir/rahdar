import type { ReactNode } from 'react';
import { Stack, Text } from '@mantine/core';
import { CodeHighlight } from '@mantine/code-highlight';

import type { components } from '../kernel/api/schema.d.ts';
import classes from './RemedyBlock.module.css';

type Remedy = components['schemas']['FeatureRemedyView'];

/** The language a snippet is shown in, from its media type. */
function languageOf(mediaType: string | null | undefined): string {
  return mediaType === 'application/xml' ? 'xml' : 'bash';
}

/**
 * How to turn a feature on, in whichever form its kind takes: a release to upgrade to, a setting to change with the
 * exact text to copy, a plugin to enable on the broker, the rights to grant the connection's account, or what a Rahdar
 * plugin says. The one rendering of it, in Supported features and on the page of a feature that is not available.
 *
 * <p>A reader who may not see the connection's details gets the kind of change without its text: `redacted` says so
 * in place of the text.
 */
export function RemedyBlock({
  remedy,
  redacted = false,
  action,
}: Readonly<{
  remedy: Remedy | null | undefined;
  /** The ledger was withheld from this reader, so a remedy has no text. */
  redacted?: boolean;
  /** A step Rahdar can take for the reader, such as allowing a new attempt. */
  action?: ReactNode;
}>) {
  if (!remedy) {
    return (
      <Text size="sm" c="dimmed">
        Nothing on the broker turns this on.
      </Text>
    );
  }
  if (redacted && remedy.text === '') {
    return (
      <Text size="sm" c="dimmed">
        Someone who can edit this cluster's connection can see how to turn it on.
      </Text>
    );
  }
  return (
    <Stack gap="xs">
      <Text size="sm">{remedy.text}</Text>
      {remedy.snippet ? (
        <CodeHighlight
          className={classes.snippet}
          code={remedy.snippet.trimEnd()}
          language={languageOf(remedy.mediaType)}
          copyLabel="Copy"
          copiedLabel="Copied"
        />
      ) : null}
      {action}
    </Stack>
  );
}
