import { Button, Code, Stack, TagsInput, Text } from '@mantine/core';

import { useReplyDestinationResolution } from './useReplyDestinationResolution.ts';
import classes from './rr.module.css';
import { formatNumber } from '../../ui/number.ts';

const PREVIEW_LIMIT = 6;

export interface ReplyDestinationsInputProps {
  clusterId: string;
  value: string[];
  onChange: (value: string[]) => void;
  label?: string;
  w?: number | string;
}

/**
 * The reply half of an expectation: a set of literal destinations or `*` globs.
 *
 * A single field could not hold the answer for either cluster Rahdar has been
 * pointed at — both answer on a shared reply subscription per responder, named per broker
 * node in one and per client host in the other — so an operator faced with one box
 * left it empty, which is the one value that makes a shared-subscription flow impossible to
 * join. This input therefore does two things a plain text field cannot: it takes
 * several entries, and it distinguishes "I meant temporary subscriptions" from "I have not
 * filled this in" by saying out loud what an empty set means.
 *
 * The saying-out-loud is {@link ReplyDestinationsHelp}, which the caller renders below
 * the form row rather than under the field: four lines of prose inside a
 * bottom-aligned row was what pushed this control above every other one on the form.
 */
export function ReplyDestinationsInput({
  clusterId,
  value,
  onChange,
  label = 'Reply destinations',
  w,
}: Readonly<ReplyDestinationsInputProps>) {
  const { known } = useReplyDestinationResolution(clusterId, value);

  return (
    <TagsInput
      label={label}
      placeholder={value.length === 0 ? 'orders.reply.*' : undefined}
      value={value}
      onChange={onChange}
      data={known}
      splitChars={[',', ' ']}
      clearable
      w={w}
      aria-describedby="reply-destinations-help"
    />
  );
}

/** What the patterns resolve to right now, or that they match nothing yet. */
function resolvedWords(count: number, preview: string, overflow: number): string {
  if (count === 0) return 'Matches nothing on this cluster yet. Tracing begins when a matching subscription appears.';
  const more = overflow > 0 ? ` and ${overflow} more` : '';
  return `Resolves to ${formatNumber(count)} destination${count === 1 ? '' : 's'}: ${preview}${more}`;
}

/** What an empty set means, what a glob covers, and what it resolves to right now. */
export function ReplyDestinationsHelp({ clusterId, value }: Readonly<{ clusterId: string; value: string[] }>) {
  const { resolved, unmatched, isError, retry } = useReplyDestinationResolution(clusterId, value);

  const preview = resolved.slice(0, PREVIEW_LIMIT).join(', ');
  const overflow = resolved.length - PREVIEW_LIMIT;

  return (
    <Stack gap="xs">
      <Text id="reply-destinations-help" size="xs" c="dimmed">
        {value.length === 0 ? (
          <>
            Leave empty for <strong>temporary subscriptions</strong> named by <Code>replyTo</Code>. Name a shared reply
            subscription here, or its replies cannot be joined to requests.
          </>
        ) : (
          <>
            <Code>*</Code> matches any characters, so <Code>orders.reply.*</Code> also covers future subscriptions.
            Patterns match the whole name. <Code>#</Code> is not a wildcard here.
          </>
        )}
      </Text>
      {value.length > 0 && !isError ? (
        <Text
          size="xs"
          c={resolved.length === 0 ? undefined : 'dimmed'}
          className={resolved.length === 0 ? classes.warn : undefined}
        >
          {resolvedWords(resolved.length, preview, overflow)}
        </Text>
      ) : null}
      {unmatched.length > 0 && resolved.length > 0 ? (
        <Text size="xs" className={classes.warn}>
          Nothing matches {unmatched.map((p) => `"${p}"`).join(', ')} yet.
        </Text>
      ) : null}
      {isError ? (
        <Text size="xs" c="dimmed">
          This cluster&rsquo;s destinations could not be read, so matches are not shown. Patterns are still saved and
          used.{' '}
          <Button variant="subtle" size="compact-xs" onClick={retry}>
            Retry
          </Button>
        </Text>
      ) : null}
    </Stack>
  );
}
