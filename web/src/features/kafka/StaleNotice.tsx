import { Button } from '@mantine/core';

import { Notice } from '../../ui/Notice.tsx';

/**
 * What a review says when what it read has changed under it: the change is not applied, and one press reads the state again
 * and shows what the change would do now.
 */
export function StaleNotice({ what, onReviewAgain }: Readonly<{ what: string; onReviewAgain: () => void }>) {
  return (
    <Notice
      tone="warning"
      title="Changed since this review"
      action={
        <Button size="xs" variant="default" onClick={onReviewAgain}>
          Review again
        </Button>
      }
    >
      {what} changed after you reviewed this, so nothing was applied.
    </Notice>
  );
}
