import { Stack, Text } from '@mantine/core';

import { Notice } from '../../ui/Notice.tsx';
import { RemedyBlock } from '../../ui/RemedyBlock.tsx';
import type { MessagePageView } from './api.ts';

/**
 * The page is a window of the queue, not all of it: the broker bounded the browse. Says what bounded it and, where
 * one exists, the setting that widens it. The total stays exact, so the notice never reads as a count.
 */
export function BrowseWindowNotice({ bound }: Readonly<{ bound: NonNullable<MessagePageView['bound']> }>) {
  return (
    <Notice tone="info" title="This page is a window of the queue">
      <Stack gap="xs">
        <Text size="sm">{bound.reason}</Text>
        {bound.remedy ? <RemedyBlock remedy={{ kind: 'CONFIGURATION', ...bound.remedy }} /> : null}
      </Stack>
    </Notice>
  );
}
