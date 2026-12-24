import type { ReactNode } from 'react';
import { Link } from '@tanstack/react-router';

import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { ADMIN_GROUPS, useSlot } from '../slots.ts';
import { SectionLinks } from './SectionNav.tsx';
import nav from './SectionNav.module.css';
import classes from './AdminPage.module.css';

/**
 * A page below a section of Administration, such as one policy or a form: the sections stay beside it with its own one
 * marked, and it starts where the section did, so opening it moves nothing but the content.
 */
export function AdminPage({
  section,
  title,
  meta,
  actions,
  children,
}: Readonly<{
  /** The id of the `admin.tabs` contribution this page belongs to. */
  section: string;
  title: string;
  meta?: ReactNode;
  actions?: ReactNode;
  children: ReactNode;
}>) {
  const tabs = useSlot('admin.tabs');
  const own = tabs.find((tab) => tab.id === section);
  const groups = ADMIN_GROUPS.map((group) => ({
    ...group,
    tabs: tabs
      .filter((tab) => tab.group === group.id)
      .map(({ id, title: name, Component }) => ({
        id,
        title: name ?? id,
        preload: (Component as { preload?: () => void }).preload,
      })),
  })).filter((group) => group.tabs.length > 0);
  return (
    <Page>
      <PageHeader
        title={title}
        parent={
          <>
            <Link to="/admin" className={classes.parent}>
              Administration
            </Link>
            <Link to="/admin" search={{ tab: section } as never} className={classes.parent}>
              {own?.title ?? section}
            </Link>
          </>
        }
        meta={meta}
        actions={actions}
      />
      <div className={nav.frame}>
        <div className={nav.root}>
          <SectionLinks label="Administration sections" groups={groups} openId={section} to="/admin" />
          <Page nested>{children}</Page>
        </div>
      </div>
    </Page>
  );
}
