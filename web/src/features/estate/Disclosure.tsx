import { useId, useState, type ReactNode } from 'react';
import { Button, Collapse } from '@mantine/core';

/**
 * A control that opens more detail under it, such as "Show this window as a table". The control stays where it is
 * and is the same element open and closed, so focus never leaves it; the detail opens with the base duration, which
 * is zero under reduced motion.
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
      <Button
        variant="subtle"
        size="compact-xs"
        aria-expanded={opened}
        aria-controls={id}
        onClick={() => setOpened((o) => !o)}
      >
        {opened ? (openLabel ?? label) : label}
      </Button>
      <Collapse expanded={opened} id={id}>
        {children}
      </Collapse>
    </div>
  );
}
