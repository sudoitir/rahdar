import type { ReactNode } from 'react';

import { breakable } from '../../ui/breakable.tsx';

const EXCEPTION_NAME = /^[A-Z]\w*(?:Exception|Error)$/;
const PACKAGE_PART = /^[a-z]\w*$/;

/**
 * Splits `org.apache.X.SomeException: message` into its short class name and message, or null when the text is not a Java
 * exception. Read by hand, not by one pattern with nested repeats, so a long input costs one pass.
 */
function parseException(raw: string): { name: string; message: string } | null {
  const colon = raw.indexOf(':');
  const head = (colon < 0 ? raw : raw.slice(0, colon)).trim();
  const parts = head.split('.');
  const name = parts.pop() ?? '';
  if (parts.length === 0 || !EXCEPTION_NAME.test(name) || !parts.every((p) => PACKAGE_PART.test(p))) return null;
  return { name, message: colon < 0 ? '' : raw.slice(colon + 1).trim() };
}

/** What the broker's well-known refusals mean for an operator, where its own message says little. */
const PLAIN: Record<string, string> = {
  SecurityDisabledException: 'The cluster has no authorizer.',
  ClusterAuthorizationException: 'The account Rahdar connects with is not allowed to do this on the cluster.',
  TopicAuthorizationException: 'The account Rahdar connects with is not allowed to do this on that topic.',
  GroupAuthorizationException: 'The account Rahdar connects with is not allowed to do this on that group.',
  InvalidRequestException: 'The cluster rejected the request as invalid.',
  UnsupportedVersionException: 'The cluster is too old for this.',
};

export interface Cause {
  /** What happened, in words. */
  plain: string;
  /** The exception's short name, kept for whoever searches the logs; absent when the cause was not one. */
  technical?: string;
}

/** A Java exception's text as an operator reads it: the meaning first, the short class name second, no package. */
export function causeOf(raw: string): Cause {
  const parsed = parseException(raw.trim());
  if (!parsed) return { plain: raw.trim() };
  return { plain: PLAIN[parsed.name] ?? (parsed.message || parsed.name), technical: parsed.name };
}

/** A cause in a table cell or a banner: the meaning, then the class name beneath it on a line that never breaks. */
export function CauseText({ raw, prefix }: Readonly<{ raw: string; prefix?: string }>): ReactNode {
  const { plain, technical } = causeOf(raw);
  return (
    <>
      {prefix ? `${prefix} ` : ''}
      {breakable(plain)}
      {technical ? (
        <>
          <br />
          <span style={{ whiteSpace: 'nowrap', opacity: 0.8 }}>{technical}</span>
        </>
      ) : null}
    </>
  );
}
