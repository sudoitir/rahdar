import { useEffect, useRef, type ReactNode } from 'react';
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
 * A snippet that scrolls sideways is a scroll region the keyboard can reach: Mantine's viewport takes no props, so the
 * wrapper names it and gives it a tab stop (WCAG 2.1.1).
 */
function Snippet({ code, language }: Readonly<{ code: string; language: string }>) {
  const wrap = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const viewport = wrap.current?.querySelector<HTMLElement>('[data-scrollbars]');
    if (!viewport) return;
    viewport.tabIndex = 0;
    viewport.setAttribute('role', 'region');
    viewport.setAttribute('aria-label', 'Snippet, scrollable');
  }, [code]);
  return (
    <div ref={wrap} className={classes.wrap}>
      <CodeHighlight
        className={classes.snippet}
        code={code}
        language={language}
        copyLabel="Copy"
        copiedLabel="Copied"
      />
    </div>
  );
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
    <Stack gap="xs" miw={0} maw="100%">
      <Text size="sm">{remedy.text}</Text>
      {remedy.snippet ? <Snippet code={remedy.snippet.trimEnd()} language={languageOf(remedy.mediaType)} /> : null}
      {action}
    </Stack>
  );
}
