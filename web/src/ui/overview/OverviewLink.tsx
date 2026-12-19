import linkClasses from '../InlineLink.module.css';
import { followInApp } from '../inAppNavigation.ts';
import { overviewHref, type OverviewLink } from './links.ts';

/**
 * A link of an overview part. It is an anchor, so a modified click opens a new tab, and a plain click moves inside
 * the app without a reload. `children` replaces the label as the visible text; `ariaLabel` names the link when the
 * label alone would not say what it opens, such as an "Open" in a list of many.
 */
export function OverviewAnchor({
  link,
  ariaLabel,
  children,
}: Readonly<{ link: OverviewLink; ariaLabel?: string; children?: string }>) {
  const href = overviewHref(link);
  return (
    <a className={linkClasses.link} href={href} aria-label={ariaLabel} onClick={(event) => followInApp(event, href)}>
      {children ?? link.label}
    </a>
  );
}
