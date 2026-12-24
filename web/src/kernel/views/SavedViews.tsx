import { useEffect, useEffectEvent, useLayoutEffect, useMemo, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from '@tanstack/react-router';

import { LoadingState } from '../../ui/LoadingState.tsx';
import { PageViews } from '../../ui/PageTrail.ts';
import { TableLayouts } from '../../ui/table/index.ts';
import { readWindow, withoutWindow } from '../time/window.ts';
import { isBare, readSaved, searchOf } from './address.ts';
import { useSavedViews, type SavedView } from './api.ts';
import { defaultViewOf } from './defaultView.ts';
import { useViewPage } from './page.ts';
import { ViewMenu } from './ViewMenu.tsx';

/** How long a page waits for its view before it is drawn without; a link is still filled in when it comes. */
const WAIT_MS = 1500;

/**
 * Opens saved views. The address names the open one beside the filter and sort it filled in (`savedSearch`), so a
 * reload and a bookmark show the same page. A copied link names only the view and is filled in here, and a page opened
 * from inside the console with nothing in its address gets the view the viewer chose for it. The page is drawn once
 * that is done, so it does not ask for the unfiltered list first.
 */
export function SavedViews({ children }: Readonly<{ children: ReactNode }>) {
  const navigate = useNavigate();
  const { pathname, search: raw, state } = useLocation();
  const entry = state.__TSR_key;
  const search = raw as Record<string, unknown>;
  const page = useViewPage();
  const views = useSavedViews();
  const [arrived, setArrived] = useState<string>();
  const [filling, setFilling] = useState(false);
  // The page the wait ran out on.
  const [late, setLate] = useState<string>();
  // The history entries shown as they were, which Back must show again.
  const [shownEntries] = useState(() => new Set<string>());
  const [round, setRound] = useState(0);

  const { id: saved, fill } = readSaved(search);
  // The first address of a tab may be a link to a time, which must show what its sender saw.
  const linked = arrived === undefined && readWindow(search) !== undefined;
  const visited = entry !== undefined && shownEntries.has(entry);
  const chosen =
    page && arrived !== pathname && isBare(search) && !linked && !visited ? defaultViewOf(page.id) : undefined;
  const wanted = page && fill ? saved : chosen;
  const target = wanted && page ? views.data?.find((view) => view.id === wanted && view.page === page.id) : undefined;
  const pending = Boolean(wanted) && views.isPending;
  const drawn = late === pathname;

  useEffect(() => {
    if (!pending) return;
    const timer = setTimeout(() => setLate(pathname), WAIT_MS);
    return () => clearTimeout(timer);
  }, [pending, pathname]);

  const show = useEffectEvent((view: SavedView) => {
    setFilling(true);
    const asked = Object.fromEntries(Object.entries(withoutWindow(search)).filter(([key]) => key !== 'saved'));
    void navigate({
      to: '.',
      replace: true,
      search: { ...searchOf(view, search), ...asked } as never,
    }).finally(() => setFilling(false));
  });
  useLayoutEffect(() => {
    // A page drawn without its default view stays as it is; someone may already be working on it.
    if (pending && !(drawn && chosen)) return;
    if (!target && entry !== undefined) shownEntries.add(entry);
    // Before the address changes: a value the page does not take must not be filled in for ever.
    setArrived(pathname);
    if (target) show(target);
  }, [pending, drawn, chosen, target, pathname, entry, shownEntries]);

  const open = page && saved ? views.data?.find((view) => view.id === saved && view.page === page.id) : undefined;
  const id = open && `${open.id}:${round}`;
  const tables = open?.tables;
  const layouts = useMemo(() => (id && tables ? { id, layouts: tables } : null), [id, tables]);

  if (!drawn && (pending || filling || target)) return <LoadingState label="Opening the view" />;
  return (
    <TableLayouts.Provider value={layouts}>
      <PageViews.Provider
        value={
          page ? (
            <ViewMenu
              key={page.id}
              page={page}
              views={views.data ?? []}
              failed={views.isError}
              open={open}
              missing={saved !== undefined && !open && views.isSuccess}
              onStartAgain={() => setRound((n) => n + 1)}
            />
          ) : null
        }
      >
        {children}
      </PageViews.Provider>
    </TableLayouts.Provider>
  );
}
