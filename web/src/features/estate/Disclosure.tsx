import { useId, useState, type ReactNode } from 'react';
import { Collapse, UnstyledButton } from '@mantine/core';
import { IconChevronRight } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import classes from './Disclosure.module.css';

/**
 * A control that opens more detail under it, such as "Show this window as a table". It reads as the page's other
 * inline actions (the link underline, a chevron that turns when open), and stays where it is as the same element open
 * and closed, so focus never leaves it; the detail opens with the base duration, which is zero under reduced motion.
 */
export function Disclosure({
  label,
  openLabel,
  children,
}: Readonly<{ label: string; openLabel?: string; children: ReactNode }>) {
  const [opened, setOpened] = useState(false);
  const id = useId();
  return (
    <div>
      <UnstyledButton
        className={`${linkClasses.link} ${classes.toggle}`}
        aria-expanded={opened}
        aria-controls={id}
        onClick={() => setOpened((o) => !o)}
      >
        <IconChevronRight size={ICON.sm} aria-hidden className={classes.chevron} />
        {opened ? (openLabel ?? label) : label}
      </UnstyledButton>
      <Collapse expanded={opened} id={id}>
        {children}
      </Collapse>
    </div>
  );
}
