import { useContext, type ReactNode } from 'react';
import { Text, Title } from '@mantine/core';

import classes from './PageHeader.module.css';
import { PageStatus, PageTrail, PageViews } from './PageTrail.ts';
import { TableControlsHost } from './table/TableControlsHost.tsx';

/**
 * One line: the trail, ending in the page's one h1 in the same type, what qualifies it, and the page's actions at the
 * end. A description is for a page whose name does not say what it is; most need none. The title stands on the same
 * height on every page, with or without actions, whatever qualifies it.
 */
export function PageHeader({
  title,
  parent,
  description,
  meta,
  actions,
}: Readonly<{
  /** Names the view; rendered as the page's h1. */
  title: string;
  /** The page this one was opened from, between the cluster and the title. */
  parent?: ReactNode;
  /** One sentence on what the view shows, when its title does not. */
  description?: ReactNode;
  /** What qualifies the title, on its line. */
  meta?: ReactNode;
  /** The page's own actions, on the end side. */
  actions?: ReactNode;
}>) {
  const trail = useContext(PageTrail);
  const views = useContext(PageViews);
  const { setHost } = useContext(PageStatus);
  return (
    <div className={classes.root} data-as-controls="title">
      <div className={classes.row}>
        <div className={classes.path}>
          <div className={classes.place}>
            <nav aria-label="Breadcrumb" className={classes.trail}>
              {trail}
              {parent}
            </nav>
            <Title order={1} className={classes.title}>
              {title}
            </Title>
            {views}
          </div>
          {meta ? <div className={classes.meta}>{meta}</div> : null}
          <div ref={setHost} className={classes.status} />
        </div>
        <div className={classes.actions}>
          <TableControlsHost />
          {actions}
        </div>
      </div>
      {description ? (
        <Text size="sm" component="div" className={classes.description}>
          {description}
        </Text>
      ) : null}
    </div>
  );
}
