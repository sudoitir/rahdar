/** Puts the focus back in a list when the pane beside it goes, so a keyboard goes on from the row it was on. */
export function focusList(label: string): void {
  const grids = [...document.querySelectorAll<HTMLElement>('[role="grid"]')];
  const grid = grids.find((g) => g.getAttribute('aria-label') === label);
  grid?.querySelector<HTMLElement>('[tabindex="0"]')?.focus({ preventScroll: true });
}
