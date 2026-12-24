import { useRef, useState, useSyncExternalStore } from 'react';
import { Button, Menu, Text } from '@mantine/core';
import { IconBookmark, IconBookmarkFilled, IconCheck } from '@tabler/icons-react';
import { useLocation, useNavigate } from '@tanstack/react-router';

import { ICON } from '../../ui/icons.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { announceStored } from '../../ui/stored.ts';
import { EMPTY_TABLE_STATE, onLayouts, parseTableState, readTableState, shownLayouts } from '../../ui/table/index.ts';
import { readWindow, withoutWindow } from '../time/window.ts';
import { NO_VIEW, searchOf, viewLink } from './address.ts';
import { draftOf, useSaveView, type SavedView } from './api.ts';
import { defaultViewKey, defaultViewOf } from './defaultView.ts';
import { heldSearch, sameValue, searchDiffers, type ViewPage } from './page.ts';
import { ViewDialog } from './ViewDialog.tsx';
import classes from './ViewMenu.module.css';

const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };

/** Who a view is from, for one that is not the viewer's own; for their own, who else sees it. */
function audienceOf(view: SavedView): string | undefined {
  if (!view.mine) return view.team ? `${view.owner}, ${view.team.name}` : view.owner;
  if (view.audience === 'EVERYONE') return 'Everyone';
  return view.team?.name;
}

/** The page's saved views, after its title: open one, save what is shown, share it. */
export function ViewMenu({
  page,
  views,
  failed,
  open,
  missing,
  onStartAgain,
}: Readonly<{
  page: ViewPage;
  views: SavedView[];
  /** The views could not be read. */
  failed: boolean;
  open: SavedView | undefined;
  /** The address names a view that is gone or not shared with the viewer. */
  missing: boolean;
  /** Puts the tables back to the open view's columns. */
  onStartAgain: () => void;
}>) {
  const navigate = useNavigate();
  const { pathname, search: raw } = useLocation();
  const search = raw as Record<string, unknown>;
  const layouts = useSyncExternalStore(onLayouts, shownLayouts);
  const save = useSaveView();
  const [dialog, setDialog] = useState<'new' | 'edit' | null>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  // The menu item that opened the dialog is gone, so the focus goes back to what opened the menu.
  const closeDialog = () => {
    setDialog(null);
    requestAnimationFrame(() => trigger.current?.focus({ preventScroll: true }));
  };
  const [first, setFirst] = useState(() => defaultViewOf(page.id));

  const own = views.filter((view) => view.page === page.id);
  const tableOf = (view: SavedView, key: string) =>
    key in view.tables ? parseTableState(JSON.stringify(view.tables[key])) : readTableState(key);
  const changed =
    open !== undefined &&
    (searchDiffers(open.search, search, page.keeps) ||
      [...layouts].some(([key, state]) => !sameValue(state, tableOf(open, key))));

  /** The page as it is now. A table on another tab of it keeps what the open view says. */
  const shown = () => ({
    page: page.id,
    search: heldSearch(search, page.keeps),
    tables: {
      ...open?.tables,
      ...Object.fromEntries(
        [...layouts].filter(([key, state]) => key in (open?.tables ?? {}) || !sameValue(state, EMPTY_TABLE_STATE)),
      ),
    } as Record<string, never>,
  });
  const go = (view: SavedView | undefined) =>
    void navigate({
      to: '.',
      search: (view ? searchOf(view, search) : { ...readWindow(search), ...(first && { saved: NO_VIEW }) }) as never,
    });
  const setDefault = (id: string) => {
    const key = defaultViewKey(page.id);
    try {
      localStorage.setItem(key, id);
      announceStored(key);
      setFirst(id || undefined);
    } catch {
      notify.copied({ message: 'This browser refused to keep that', failed: true });
    }
  };
  const copyLink = (view: SavedView) => {
    const link = `${globalThis.location.origin}${pathname}?${viewLink(view.id)}`;
    const refused = () => notify.copied({ message: 'The browser refused the copy', failed: true });
    if (!navigator.clipboard) return refused();
    navigator.clipboard.writeText(link).then(() => notify.copied({ message: 'Link copied' }), refused);
  };
  const saveChanges = (view: SavedView) => {
    const now = shown();
    save.mutate(
      {
        id: view.id,
        draft: { ...draftOf(view), ...now, search: readWindow(view.search) ? now.search : withoutWindow(now.search) },
      },
      {
        onError: (error) =>
          notify.settle(error, {
            action: SAVE,
            subject: view.name,
            cause: error.message,
            next: 'The page still shows your changes.',
          }),
      },
    );
  };

  let label = 'Views';
  if (open) label = open.name;
  else if (missing) label = 'View not available';

  return (
    <>
      <Menu position="bottom-start" width={288}>
        <Menu.Target>
          <Button
            ref={trigger}
            variant="subtle"
            size="xs"
            className={classes.trigger}
            data-open-view={open ? true : undefined}
            aria-label={open ? `View: ${open.name}${changed ? ', changed' : ''}` : label}
            leftSection={
              open ? (
                <IconBookmarkFilled size={ICON.sm} aria-hidden className={classes.mark} />
              ) : (
                <IconBookmark size={ICON.sm} aria-hidden />
              )
            }
          >
            <span className={classes.name}>{label}</span>
            {changed ? <span className={classes.changed}>Changed</span> : null}
          </Button>
        </Menu.Target>
        <Menu.Dropdown className={classes.dropdown}>
          {own.length > 0 ? (
            <div className={classes.list}>
              {own.map((view) => (
                <Menu.Item
                  key={view.id}
                  aria-current={view.id === open?.id ? 'true' : undefined}
                  onClick={() => go(view)}
                  leftSection={
                    <IconCheck
                      size={ICON.sm}
                      aria-hidden
                      className={classes.check}
                      data-on={view.id === open?.id || undefined}
                    />
                  }
                  rightSection={
                    <span className={classes.from}>
                      {[audienceOf(view), view.id === first ? 'opens first' : undefined].filter(Boolean).join(' · ')}
                    </span>
                  }
                >
                  <span className={classes.item}>{view.name}</span>
                </Menu.Item>
              ))}
            </div>
          ) : (
            <Text size="sm" className={classes.empty}>
              {failed ? 'The views could not be read.' : 'Filter and arrange the page, then save it here.'}
            </Text>
          )}
          <Menu.Divider />
          {open?.mine && changed ? <Menu.Item onClick={() => saveChanges(open)}>Save changes</Menu.Item> : null}
          {open && changed ? (
            <Menu.Item
              onClick={() => {
                onStartAgain();
                go(open);
              }}
            >
              Discard changes
            </Menu.Item>
          ) : null}
          <Menu.Item onClick={() => setDialog('new')}>Save as a new view…</Menu.Item>
          {open ? (
            <>
              <Menu.Item onClick={() => copyLink(open)}>Copy link</Menu.Item>
              {open.mine ? <Menu.Item onClick={() => setDialog('edit')}>Rename, share or delete…</Menu.Item> : null}
              <Menu.Item onClick={() => setDefault(open.id === first ? '' : open.id)}>
                {open.id === first ? `Stop opening ${page.label} with it` : `Always open ${page.label} with it`}
              </Menu.Item>
            </>
          ) : null}
          {open || missing ? <Menu.Item onClick={() => go(undefined)}>Close view</Menu.Item> : null}
        </Menu.Dropdown>
      </Menu>
      {dialog ? (
        <ViewDialog
          view={dialog === 'edit' ? open : undefined}
          shown={shown()}
          timed={open !== undefined && readWindow(open.search) !== undefined}
          onClose={closeDialog}
          onSaved={(view) => {
            closeDialog();
            if (view.id !== open?.id) go(view);
          }}
          onDeleted={() => {
            closeDialog();
            go(undefined);
          }}
        />
      ) : null}
    </>
  );
}
