import { Fragment, type ReactNode } from 'react';

/** A text with a break offered after each separator (. = , / : -), so it wraps there and never inside a name. */
export function breakable(text: string): ReactNode[] {
  return text.split(/(?<=[.=,/:-])/).map((part, i) => (
    <Fragment key={`${i}-${part}`}>
      {part}
      <wbr />
    </Fragment>
  ));
}
