import { useCallback, useEffect, useMemo, useRef, type ComponentType } from 'react';

import { ActionCollectorContext, type CollectAction, type CollectedAction } from '../../ui/actionCollector.ts';
import { useClusterSlot } from '../shell/useClusterSlot.ts';
import type { SlotName } from '../slots.ts';
import { useActionHost } from './hostContext.ts';
import { ACTION_SECTIONS, type ActionKind, type ActionSection, type ActionTargets } from './types.ts';

export interface PaletteAction extends CollectedAction {
  /** Stays the same while the action is offered. */
  id: string;
  section: ActionSection;
}

/** Gives one contribution's items their place among all of them. */
function Collected({
  at,
  collect,
  Item,
  props,
}: Readonly<{ at: number; collect: CollectAction; Item: ComponentType<object>; props: object }>) {
  const collectHere = useCallback<CollectAction>((id, action) => collect(`${at}:${id}`, action), [at, collect]);
  return (
    <ActionCollectorContext.Provider value={collectHere}>
      <Item {...props} />
    </ActionCollectorContext.Provider>
  );
}

/**
 * What can be done to one resource, for the command palette: the items of its row menu (`ResourceActions`), in the same
 * order, with the same permissions and the same dialogs. It draws nothing; `onActions` gets the list whenever it changes.
 */
export function PaletteActions<K extends ActionKind>({
  kind,
  clusterId,
  target,
  onActions,
}: Readonly<{
  kind: K;
  clusterId: string;
  target: ActionTargets[K];
  onActions: (targetId: string, actions: PaletteAction[]) => void;
}>) {
  const contributions = useClusterSlot(`${kind}.actions` as `${K}.actions` & SlotName, clusterId);
  const host = useActionHost();
  const sections = ACTION_SECTIONS.flatMap(({ id }) => contributions.filter((c) => (c.section ?? 'open') === id));
  const sectionAt = useRef<ActionSection[]>([]);
  sectionAt.current = sections.map((c) => c.section ?? 'open');

  const targetId = 'id' in target ? target.id : '';
  const found = useRef(new Map<string, CollectedAction>());
  const report = useRef(onActions);
  useEffect(() => {
    report.current = onActions;
  });
  const queued = useRef(false);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  // The items arrive one by one, in one commit: they are reported once, together.
  const collect = useCallback<CollectAction>(
    (id, action) => {
      if (action) found.current.set(id, action);
      else found.current.delete(id);
      if (queued.current) return;
      queued.current = true;
      queueMicrotask(() => {
        queued.current = false;
        if (!mounted.current) return;
        const place = (key: string) => Number(key.slice(0, key.indexOf(':')));
        report.current(
          targetId,
          [...found.current.entries()]
            .sort(([a], [b]) => place(a) - place(b))
            .map(([key, item]) => ({ ...item, id: key, section: sectionAt.current[place(key)] ?? 'open' })),
        );
      });
    },
    [targetId],
  );

  const props = useMemo<object>(() => ({ clusterId, target, host, mode: 'act' }), [clusterId, target, host]);
  // Hidden: a contribution may draw something that is not an `ActionMenuItem`, which has no place here.
  return (
    <div hidden>
      {sections.map((c, at) => (
        <Collected key={c.id} at={at} collect={collect} Item={c.Component as ComponentType<object>} props={props} />
      ))}
    </div>
  );
}
