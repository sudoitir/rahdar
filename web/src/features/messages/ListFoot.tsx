import type { ReactNode } from 'react';
import { Button } from '@mantine/core';

import classes from './Records.module.css';

/** One way on from the page. */
export interface Step {
  label: string;
  /** The whole name, where the label is short for it. */
  name?: string;
  disabled?: boolean;
  onStep: () => void;
}

/** Under the list, where a reader gets to its end: where the page stands, and the ways on from it. */
export function ListFoot({
  words,
  steps,
  inert = false,
}: Readonly<{
  words: ReactNode[];
  steps: Step[];
  /** The next page is on its way: the ways on wait for it, and keep their place and the focus. */
  inert?: boolean;
}>) {
  const said = words.filter(Boolean);
  if (said.length === 0 && steps.length === 0) return null;
  return (
    <div className={classes.foot} role="group" aria-label="Pages">
      <p aria-live="polite">
        {said.map((word, i) => (
          <span key={i}>{word}</span>
        ))}
      </p>
      {steps.map(({ label, name, disabled, onStep }) => (
        <Button
          key={label}
          size="xs"
          variant="default"
          aria-label={name}
          disabled={disabled}
          onClick={inert ? undefined : onStep}
        >
          {label}
        </Button>
      ))}
    </div>
  );
}
