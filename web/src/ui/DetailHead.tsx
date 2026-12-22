import type { ReactNode } from 'react';
import { ActionIcon } from '@mantine/core';
import { IconX } from '@tabler/icons-react';

import classes from './DetailHead.module.css';
import { ICON } from './icons.ts';

/** The head of a pane beside a list: what is open, what qualifies it, what can be done, and the way to close it. */
export function DetailHead({
  title,
  meta,
  actions,
  closeLabel,
  onClose,
}: Readonly<{
  title: string;
  meta?: ReactNode;
  actions?: ReactNode;
  closeLabel: string;
  onClose: () => void;
}>) {
  return (
    <header className={classes.head} data-as-controls="pane">
      <div className={classes.row}>
        <h2 className={classes.title} title={title}>
          {title}
        </h2>
        <ActionIcon variant="subtle" color="var(--as-text-dimmed)" aria-label={closeLabel} onClick={onClose}>
          <IconX size={ICON.md} aria-hidden />
        </ActionIcon>
      </div>
      {meta ? <p className={classes.meta}>{meta}</p> : null}
      {actions ? <div className={classes.actions}>{actions}</div> : null}
    </header>
  );
}
