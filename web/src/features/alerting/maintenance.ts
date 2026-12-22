import { instantOfWallClock } from '../../kernel/time/timezone.ts';
import type { MaintenanceRequest, MaintenanceView } from './api.ts';

export type Phase = 'open' | 'planned' | 'ended';

export function phaseOf(window: Pick<MaintenanceView, 'startsAt' | 'endsAt'>, now: number): Phase {
  if (Date.parse(window.endsAt) <= now) return 'ended';
  return Date.parse(window.startsAt) > now ? 'planned' : 'open';
}

/** How long a window lasts, in minutes, as the form offers it. */
export const LASTS = [
  { value: '30', label: '30 minutes' },
  { value: '60', label: '1 hour' },
  { value: '120', label: '2 hours' },
  { value: '240', label: '4 hours' },
  { value: '480', label: '8 hours' },
  { value: '1440', label: '1 day' },
  { value: '10080', label: '7 days' },
] as const;

export interface MaintenanceDraft {
  reason: string;
  subscriptionPattern: string;
  /** What a `datetime-local` field holds, in the zone the page shows; empty starts now. */
  startsAt: string;
  lasts: string;
}

/** The window a draft asks for. Its start is what the reader's clock on screen says, whichever zone that is. */
export function requestOf(draft: MaintenanceDraft, zone?: string): MaintenanceRequest {
  return {
    startsAt: draft.startsAt ? instantOfWallClock(draft.startsAt, zone)?.toISOString() : undefined,
    minutes: Number(draft.lasts),
    subscriptionPattern: draft.subscriptionPattern.trim() || undefined,
    reason: draft.reason.trim(),
  };
}

export const coversWords = (window: Pick<MaintenanceView, 'subscriptionPattern'>): string =>
  window.subscriptionPattern ? `Subscriptions ${window.subscriptionPattern}` : 'Every alert';
