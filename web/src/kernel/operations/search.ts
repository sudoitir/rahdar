import type { OperationShow } from './api.ts';

/** The open tab, as the URL names it. The first one, every operation, has no name. */
export type OperationsTab = 'mine' | 'waiting';

export interface OperationsSearch {
  tab?: OperationsTab;
  show?: OperationShow;
}

/** What a list can be narrowed to. */
export const SHOW: { value: OperationShow; label: string }[] = [
  { value: 'wrong', label: 'Went wrong' },
  { value: 'running', label: 'Running' },
  { value: 'held', label: 'Waiting for approval' },
];

/** What the address of the operations list may say; anything else is dropped. */
export function operationsSearch(raw: Record<string, unknown>): OperationsSearch {
  const tab = raw.tab === 'mine' || raw.tab === 'waiting' ? raw.tab : undefined;
  const show = SHOW.find((option) => option.value === raw.show)?.value;
  return { ...(tab && { tab }), ...(show && tab !== 'waiting' && { show }) };
}
