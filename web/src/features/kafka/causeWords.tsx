import type { ReactNode } from 'react';

import { breakable } from '../../ui/breakable.tsx';

const JAVA_EXCEPTION = /^(?:[a-z][\w]*\.)+([A-Z]\w*(?:Exception|Error))(?::\s*(.*))?$/s;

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
  const match = JAVA_EXCEPTION.exec(raw.trim());
  if (!match) return { plain: raw.trim() };
  const [, name, message] = match;
  return { plain: PLAIN[name] ?? (message?.trim() || name), technical: name };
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
