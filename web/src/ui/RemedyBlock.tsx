import { Fragment, type ReactNode } from 'react';
import { ActionIcon, CopyButton, Stack, Text, Tooltip } from '@mantine/core';
import { IconCheck, IconCopy } from '@tabler/icons-react';

import type { components } from '../kernel/api/schema.d.ts';
import { breakable } from './breakable.tsx';
import classes from './RemedyBlock.module.css';

type Remedy = components['schemas']['FeatureRemedyView'];

/** A feature the cluster's mode rules out has nothing to turn on: the driver gives the cause and no text. */
const MODE_WORDS = "This depends on the cluster's mode, not on its release or settings.";

/**
 * The text to copy, in a block of its own. The text wraps after a separator and scrolls sideways when one name is longer
 * than the block; the block is a keyboard-reachable region, and the copy button has its own column outside the text.
 */
export function Snippet({ code, label = 'Snippet' }: Readonly<{ code: string; label?: string }>) {
  return (
    <div className={classes.snippet}>
      <pre
        className={classes.text}
        role="textbox"
        aria-readonly="true"
        aria-multiline="true"
        tabIndex={0}
        aria-label={label}
      >
        <code>
          {code.split(/(?<=\s)(--[\w-]+)/).map((part, i) =>
            i % 2 === 1 ? (
              <span key={`${i}-${part}`} className={classes.flag}>
                {part}
              </span>
            ) : (
              <Fragment key={`${i}-${part}`}>{breakable(part)}</Fragment>
            ),
          )}
        </code>
      </pre>
      <CopyButton value={code}>
        {({ copied, copy }) => (
          <Tooltip label={copied ? 'Copied' : 'Copy'}>
            <ActionIcon variant="subtle" onClick={copy} aria-label={copied ? 'Copied' : 'Copy'}>
              {copied ? <IconCheck size="1rem" /> : <IconCopy size="1rem" />}
            </ActionIcon>
          </Tooltip>
        )}
      </CopyButton>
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
  /** A step Rahdar can take for the reader. */
  action?: ReactNode;
}>) {
  if (!remedy) {
    return (
      <Text size="sm" c="dimmed">
        The broker has no setting that turns this on.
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
  const text = remedy.cause === 'mode' && remedy.text === '' ? MODE_WORDS : remedy.text;
  return (
    <Stack gap="xs" miw={0} maw="100%">
      {text ? <Text size="sm">{text}</Text> : null}
      {remedy.snippet ? <Snippet code={remedy.snippet.trimEnd()} /> : null}
      {action}
    </Stack>
  );
}
