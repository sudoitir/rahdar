import { useEffect, useRef, useSyncExternalStore } from 'react';

/** One keyboard shortcut: what it does, the keys that do it, and, where the console answers them, what they run. */
export interface Shortcut {
  /** What it does, in a line read at a glance. */
  what: string;
  /** The keys, as alternatives: `[['mod', 'K']]`, `[['j'], ['k']]`. `mod` is ⌘ on a Mac and Ctrl elsewhere. */
  keys: string[][];
  /**
   * Answers the first of `keys`, when it is one key or `mod` and keys. Without it the shortcut is only listed: the part
   * that registered it answers it. `false` says there was nothing to do, so the browser keeps the key.
   */
  run?: () => unknown;
  /** Offered in the command palette too, under the group's title. */
  palette?: boolean;
}

/** The shortcuts of one part of the console, which work while that part is on screen. */
export interface ShortcutGroup {
  title: string;
  /** Position in the list of shortcuts; lower comes first. */
  order: number;
  shortcuts: Shortcut[];
}

/** Whether a combination is made of single characters, which speech input and switches press by accident (WCAG 2.1.4). */
const isSingle = (combo: readonly string[]) => combo.every((key) => /^[\x21-\x7e]$/.test(key));

/** The shortcut as it is left when single keys are turned off: without those keys, and null when it had no others. */
export function withoutSingleKeys(shortcut: Shortcut): Shortcut | null {
  const keys = shortcut.keys.filter((combo) => !isSingle(combo));
  return keys.length > 0 ? { ...shortcut, keys } : null;
}

const registered = new Map<symbol, ShortcutGroup>();
const listeners = new Set<() => void>();
let snapshot: readonly ShortcutGroup[] = [];

/** One group for each title, in order: two lists on a page have the same keys, which are listed once. */
function publish() {
  const byTitle = new Map<string, ShortcutGroup>();
  for (const group of registered.values()) {
    const known = byTitle.get(group.title);
    const fresh = group.shortcuts.filter((s) => !known?.shortcuts.some((other) => other.what === s.what));
    byTitle.set(group.title, { ...group, shortcuts: [...(known?.shortcuts ?? []), ...fresh] });
  }
  snapshot = [...byTitle.values()].sort((a, b) => a.order - b.order);
  listeners.forEach((listener) => listener());
}

/**
 * Says which shortcuts a part answers while it is mounted. The one place they are declared: the key listener, the list of
 * shortcuts and the command palette all read it, so none of them can say something the others do not.
 */
export function useShortcuts(group: ShortcutGroup) {
  const latest = useRef(group);
  useEffect(() => {
    latest.current = group;
  });
  // What the list shows. A `run` is read when it is called, so a new function alone is no news.
  const shown = JSON.stringify([
    group.title,
    group.order,
    group.shortcuts.map((s) => [s.what, s.keys, s.palette, !s.run]),
  ]);
  useEffect(() => {
    const id = Symbol(latest.current.title);
    registered.set(id, {
      ...latest.current,
      shortcuts: latest.current.shortcuts.map((shortcut, at) => ({
        ...shortcut,
        run: shortcut.run && (() => latest.current.shortcuts[at]?.run?.()),
      })),
    });
    publish();
    return () => {
      registered.delete(id);
      publish();
    };
  }, [shown]);
}

/** The shortcuts that work now. */
export function activeShortcuts(): readonly ShortcutGroup[] {
  return snapshot;
}

export function useActiveShortcuts(): readonly ShortcutGroup[] {
  return useSyncExternalStore((listener) => {
    listeners.add(listener);
    return () => listeners.delete(listener);
  }, activeShortcuts);
}
