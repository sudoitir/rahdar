import linkClasses from '../InlineLink.module.css';
import { followInApp } from '../inAppNavigation.ts';
import { overviewHref, type OverviewLink } from './links.ts';

/**
 * A link of an overview part. It is an anchor, so a modified click opens a new tab, and a plain click moves inside
 * the app without a reload. `children` replaces the label as the visible text; `ariaLabel` names the link when the
 * label alone would not say what it opens, such as an "Open" in a list of many. A `quiet` link is underlined only
 * under the pointer or the keyboard: it is for a name in a row or a cell that answers the pointer as a whole, never
 * for a link in running text.
 */
export function OverviewAnchor({
  link,
  ariaLabel,
  quiet = false,
  children,
}: Readonly<{ link: OverviewLink; ariaLabel?: string; quiet?: boolean; children?: string }>) {
  const href = overviewHref(link);
  return (
    <a
      className={quiet ? `${linkClasses.link} ${linkClasses.quiet}` : linkClasses.link}
      href={href}
      aria-label={ariaLabel}
      onClick={(event) => followInApp(event, href)}
    >
      {children ?? link.label}
    </a>
  );
}
