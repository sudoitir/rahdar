import { Button, CopyButton, VisuallyHidden } from '@mantine/core';
import {
  IconShield,
  IconShieldCheck,
  IconShieldCheckFilled,
  IconShieldHalf,
  IconShieldOff,
  IconShieldQuestion,
  IconShieldX,
  type Icon,
} from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import { Section } from '../../ui/Section.tsx';
import type { Chain, Check } from './api.ts';
import { headLine } from './checks.ts';
import classes from './Integrity.module.css';

const MARKS: Readonly<Record<Check['status'], Icon>> = {
  RUNNING: IconShield,
  VERIFIED: IconShieldCheckFilled,
  VERIFIED_WITHIN_RETENTION: IconShieldCheck,
  INCOMPLETE: IconShieldHalf,
  BROKEN: IconShieldX,
  CANCELLED: IconShieldOff,
  FAILED: IconShieldOff,
};

/** The mark of a verdict: another shape for each. The words beside it say the same. */
export function Mark({ status, inList = false }: Readonly<{ status?: Check['status']; inList?: boolean }>) {
  const Shape = status ? MARKS[status] : IconShieldQuestion;
  return (
    <span className={classes.mark}>
      <Shape size={inList ? ICON.lg : '2.5rem'} aria-hidden />
    </span>
  );
}

/** The head to copy, and what it is good for only when it is kept somewhere else. */
export function KeepHead({ chain }: Readonly<{ chain: Chain }>) {
  return (
    <Section
      title="Keep the head elsewhere"
      headingLevel={3}
      description="The head is the newest entry: its number and hash. Save it where nobody who can change this database can reach it. Only a saved head shows later that the chain was not cut or rewritten."
    >
      <CopyButton value={headLine(chain)}>
        {({ copied, copy }) => (
          <div className={classes.head}>
            <code>
              {chain.headEntry} {chain.headHash}
            </code>
            <Button variant="default" size="xs" onClick={copy}>
              {copied ? 'Copied' : 'Copy the head'}
            </Button>
            <VisuallyHidden aria-live="polite">{copied ? 'Head copied to the clipboard.' : ''}</VisuallyHidden>
          </div>
        )}
      </CopyButton>
    </Section>
  );
}
