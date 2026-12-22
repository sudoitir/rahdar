import type { ReactNode } from 'react';
import { Popover, Text, VisuallyHidden } from '@mantine/core';

import classes from './Overview.module.css';

/**
 * Words with their reason. The words are the control that explains them, as the backlog cell's figure is: a keyboard
 * reaches it, a pointer clicks it, and a screen reader hears the reason with the words.
 */
export function Reasoned({ words, reason }: Readonly<{ words: ReactNode; reason?: string | null }>) {
  if (!reason) return <span>{words}</span>;
  return (
    <Popover width="18rem" position="bottom" withArrow shadow="md">
      <Popover.Target>
        <button type="button" className={classes.explain}>
          {words}
          <VisuallyHidden component="span">: {reason}</VisuallyHidden>
        </button>
      </Popover.Target>
      <Popover.Dropdown>
        <Text size="xs">{reason}</Text>
      </Popover.Dropdown>
    </Popover>
  );
}
