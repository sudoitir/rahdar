import { useEffect, type RefObject } from 'react';

/**
 * Marks a scrolling box with `data-fade-start` and `data-fade-end` while content is hidden past that edge, so its CSS
 * can fade the edge: a list that is cut says it goes on. It follows the box's scroll, and its own and its content's
 * sizes. Nothing is set on a box that does not scroll.
 */
export function useScrollEdges(ref: RefObject<HTMLElement | null>) {
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const mark = () => {
      const start = el.scrollTop > 1;
      const end = el.scrollTop + el.clientHeight < el.scrollHeight - 1;
      el.toggleAttribute('data-fade-start', start);
      el.toggleAttribute('data-fade-end', end);
    };
    mark();
    el.addEventListener('scroll', mark, { passive: true });
    const observer = new ResizeObserver(mark);
    observer.observe(el);
    for (const child of el.children) observer.observe(child);
    return () => {
      el.removeEventListener('scroll', mark);
      observer.disconnect();
    };
  }, [ref]);
}
