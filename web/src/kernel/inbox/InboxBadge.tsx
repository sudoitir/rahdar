import { VisuallyHidden } from '@mantine/core';

import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { unreadLabel, useInboxCount } from './api.ts';

/** How many notices are unread, on the estate's Inbox entry; nothing while none are. The bell keeps the count live. */
export function InboxBadge() {
  const count = useInboxCount(true).data;
  return count && count.unread > 0 ? (
    <>
      <StatusBadge>{unreadLabel(count)}</StatusBadge>
      <VisuallyHidden> unread</VisuallyHidden>
    </>
  ) : null;
}
