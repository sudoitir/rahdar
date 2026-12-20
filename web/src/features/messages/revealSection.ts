/** Scrolls a section to the top of the view, smoothly unless the operator asked for reduced motion. */
export function revealSection(section: HTMLElement | null): void {
  if (!section) return;
  const reduced = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;
  section.scrollIntoView?.({ block: 'start', behavior: reduced ? 'auto' : 'smooth' });
}

/** Moves focus to a section's heading without scrolling, so a keyboard user lands where the page just went. */
export function focusHeading(section: HTMLElement | null): void {
  const heading = section?.querySelector<HTMLElement>('h2, h3');
  if (!heading) return;
  heading.setAttribute('tabindex', '-1');
  heading.focus({ preventScroll: true });
}
