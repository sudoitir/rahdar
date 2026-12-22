/**
 * The code the sweep runs inside the page, kept as source strings.
 *
 * The scripts are typed for Node alone (no DOM library, like the other scripts here), and Playwright
 * serialises a function to a string anyway; a string says plainly what crosses into the browser.
 */

/**
 * Installed before any page script, on every document, so it sees the whole load.
 *
 * - Layout shifts are collected from navigation start with `buffered: true`, so the swap from skeleton
 *   to content counts, which an observer started after load never sees. Shifts right after input are
 *   excluded, as the metric defines it; a sweep does not type.
 * - Content-Security-Policy violations are collected from the document, not from the console, because a
 *   blocked font or style is easy to miss in a console full of other noise.
 */
export const INIT_PROBES = `(() => {
  const sweep = (window.__sweep = { cls: 0, shifts: 0, csp: [], sources: [] });
  // Names an element well enough to find it in the source: tag, id, the first classes and its label.
  const describe = (node) => {
    if (!node || node.nodeType !== 1) return String(node && node.nodeName);
    const label = node.getAttribute('aria-label') || (node.textContent || '').trim().slice(0, 40);
    return node.tagName.toLowerCase() + (node.id ? '#' + node.id : '') +
      [...node.classList].slice(0, 3).map((c) => '.' + c).join('') + (label ? ' "' + label + '"' : '');
  };
  new PerformanceObserver((list) => {
    for (const entry of list.getEntries()) {
      if (entry.hadRecentInput) continue;
      sweep.cls += entry.value;
      sweep.shifts += 1;
      for (const source of entry.sources || []) {
        if (sweep.sources.length >= 8) break;
        const a = source.previousRect, b = source.currentRect;
        sweep.sources.push({
          value: Number(entry.value.toFixed(4)),
          at: Math.round(entry.startTime),
          node: describe(source.node),
          moved: [Math.round(b.x - a.x), Math.round(b.y - a.y), Math.round(b.width - a.width), Math.round(b.height - a.height)],
        });
      }
    }
  }).observe({ type: 'layout-shift', buffered: true });
  document.addEventListener('securitypolicyviolation', (event) => {
    sweep.csp.push({ directive: event.violatedDirective, blocked: event.blockedURI, source: event.sourceFile });
  });
})();`;

/** The scheme Mantine reads before it renders; its own storage, not `prefers-color-scheme`. */
export const storeScheme = (scheme: 'light' | 'dark') =>
  `try { localStorage.setItem('mantine-color-scheme-value', '${scheme}'); } catch {}`;

/**
 * True while something the viewer can see says it is still loading. A loader inside a hidden tab
 * panel (kept mounted) does not count: the page the viewer sees is settled.
 */
export const BUSY = `[...document.querySelectorAll('#boot-status, .mantine-Skeleton-root, .mantine-Loader-root, [aria-busy="true"], [data-loading]')].some((el) => el.checkVisibility({ visibilityProperty: true }))`;

/**
 * What breaks the rhythm of space (docs/design-system.md), one line each:
 *
 * - TOP: a control under 8 px from the application header.
 * - RIGHT: a control closer to the window's edge than the gutter.
 * - VGAP, HGAP: two controls under 6 px apart, one above the other or side by side; OVERLAP: one over the other.
 * - TIGHT: a block under 6 px from the one before it.
 *
 * A control inside a table's row, a picture or one composed control (a tab list, a segmented control, a field with its
 * own buttons) is that part's own business. Controls of one size that touch are one control on purpose: a split button, the
 * zoom buttons of a diagram, the rows of a list with a hairline between them. A bar that sticks to the window's edge covers
 * what scrolls under it, by design.
 */
const GAPS = `(() => {
  const main = document.querySelector('main');
  const header = document.querySelector('header');
  if (!main || !header) return [];
  const box = (e) => e.getBoundingClientRect();
  const seen = (e) => e.checkVisibility({ visibilityProperty: true, opacityProperty: true }) && box(e).width > 0 && box(e).height > 0;
  const name = (e) => (e.getAttribute('aria-label') || e.textContent || e.tagName).trim().slice(0, 30);
  const px = (n) => Math.round(n * 10) / 10;
  const found = new Set();
  const under = box(header).bottom, area = box(main);
  const controls = [...main.querySelectorAll('button, a[class*="Button"], input:not([type=checkbox], [type=radio], [type=hidden]), select, textarea, [role=tab]')]
    .filter((e) => seen(e) && !e.closest('table, [role=grid], [role=row], svg'));
  const ONE = '[role=tablist], [class*="SegmentedControl"], [class*="InputWrapper"], [class*="Input-wrapper"], [class*="ButtonGroup"]';
  for (const e of controls) {
    const at = box(e), top = at.top - under, end = area.right - at.right;
    if (top > -2 && top < 8) found.add('TOP ' + px(top) + ' ' + name(e));
    if (end > -200 && end < 20 && at.width < area.width - 60) found.add('RIGHT ' + px(end) + ' ' + name(e));
  }
  const stuck = (e) => {
    for (let at = e; at && at !== main; at = at.parentElement) if (getComputedStyle(at).position === 'sticky') return at;
    return null;
  };
  controls.forEach((e, i) => {
    for (const other of controls.slice(i + 1, i + 12)) {
      if (e.contains(other) || other.contains(e) || e.closest(ONE)?.contains(other)) continue;
      const a = box(e), b = box(other);
      const x = Math.max(a.left, b.left) - Math.min(a.right, b.right);
      const y = Math.max(a.top, b.top) - Math.min(a.bottom, b.bottom);
      if (stuck(e) !== stuck(other)) continue;
      const near = (m, n) => Math.abs(m - n) <= 1;
      if (y >= -1 && y <= 1.5 && near(a.left, b.left) && near(a.width, b.width)) continue;
      if (x >= -1 && x <= 0.5 && near(a.top, b.top) && near(a.height, b.height)) continue;
      const pair = ' ' + name(e) + ' | ' + name(other);
      if (x < -1 && y < -1) found.add('OVERLAP' + pair);
      else if (x < -8 && y < 6) found.add('VGAP ' + px(y) + pair);
      else if (y < -8 && x >= 0 && x < 6) found.add('HGAP ' + px(x) + pair);
    }
  });
  for (const e of main.querySelectorAll('section, table, [role=grid], [class*="Card-root"], [class*="Alert-root"], [data-as-controls=row], h2, h3')) {
    const before = e.previousElementSibling;
    if (!before || !seen(e) || !seen(before) || /^H[1-3]$/.test(before.tagName) || box(before).height <= 14) continue;
    const gap = box(e).top - box(before).bottom;
    if (gap >= -1 && gap < 6) found.add('TIGHT ' + px(gap) + ' ' + before.tagName + ' ' + name(before) + ' > ' + e.tagName + ' ' + name(e));
  }
  return [...found].slice(0, 24);
})()`;

/**
 * What the page looks like at the moment of capture: the layout shift total, policy violations, the
 * scheme Mantine actually applied, whether the page scrolls sideways, every table or scroller
 * whose content is wider than its box, and what stands too close to something else.
 */
export const MEASURE = `(() => {
  const root = document.documentElement;
  const scrollers = [];
  for (const el of document.querySelectorAll('[role="grid"], table, [class*="scroller" i], [data-table-scroller]')) {
    // A focusable, labelled box (a code block) scrolls sideways on purpose; a keyboard reaches it.
    if (el.matches('section[tabindex="0"][aria-label]:not([role])')) continue;
    if (el.scrollWidth > el.clientWidth + 1) {
      scrollers.push({
        tag: el.tagName.toLowerCase(),
        role: el.getAttribute('role'),
        className: String(el.className).slice(0, 80),
        scrollWidth: el.scrollWidth,
        clientWidth: el.clientWidth,
      });
    }
  }
  return {
    cls: window.__sweep.cls,
    shifts: window.__sweep.shifts,
    shiftSources: window.__sweep.sources,
    csp: window.__sweep.csp,
    scheme: root.getAttribute('data-mantine-color-scheme'),
    pageOverflow: root.scrollWidth > root.clientWidth ? { scrollWidth: root.scrollWidth, clientWidth: root.clientWidth } : null,
    scrollers,
    gaps: ${GAPS},
  };
})()`;

export interface Measure {
  cls: number;
  shifts: number;
  /** The elements that moved, the first eight: what shifted, when, and by how much (dx, dy, dw, dh). */
  shiftSources: { value: number; at: number; node: string; moved: number[] }[];
  csp: { directive: string; blocked: string; source: string }[];
  scheme: string | null;
  pageOverflow: { scrollWidth: number; clientWidth: number } | null;
  scrollers: { tag: string; role: string | null; className: string; scrollWidth: number; clientWidth: number }[];
  /** What stands too close to the header, the window's edge or its neighbour, in words. */
  gaps: string[];
}
