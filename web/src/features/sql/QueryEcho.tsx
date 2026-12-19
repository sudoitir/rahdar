import { useId } from 'react';
import { ActionIcon, Kbd, Tooltip, VisuallyHidden } from '@mantine/core';
import { IconPencil } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';

import { echoOf } from './queryEcho.ts';
import classes from './QueryEcho.module.css';

/**
 * The folded query: an "Edit query" button and a one-line echo. Clicking either, or pressing `e` on the page,
 * unfolds the editor, which is still mounted and keeps every edit. The full text is the echo's accessible
 * description and a tooltip that focus opens.
 */
export function QueryEcho({ query, onUnfold }: Readonly<{ query: string; onUnfold: () => void }>) {
  const fullId = useId();
  return (
    <div className={classes.echo}>
      <Tooltip label={<Kbd size="xs">e</Kbd>} position="bottom-start" openDelay={400}>
        <ActionIcon variant="subtle" size="md" aria-label="Edit query" onClick={onUnfold}>
          <IconPencil size={ICON.md} aria-hidden="true" />
        </ActionIcon>
      </Tooltip>
      <Tooltip
        label={<code>{query}</code>}
        position="bottom-start"
        openDelay={300}
        events={{ hover: true, focus: true, touch: false }}
        multiline
      >
        <button type="button" className={classes.text} aria-describedby={fullId} onClick={onUnfold}>
          {echoOf(query)}
        </button>
      </Tooltip>
      <VisuallyHidden id={fullId}>{query}</VisuallyHidden>
    </div>
  );
}
