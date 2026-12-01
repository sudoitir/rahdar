import { createContext } from 'react';

/** What a box needs from the canvas that holds it. */
export interface CanvasValue {
  clusterId: string;
  /** The box that is the canvas's one tab stop. */
  tabStop: string | null;
  /** The chosen node's box. */
  selectedId: string | null;
  register: (id: string, element: HTMLButtonElement | null) => void;
  /** A box took focus; `fromKeyboard` is false for a pointer press, which leaves the view where it is. */
  focus: (id: string, fromKeyboard: boolean) => void;
}

export const CanvasContext = createContext<CanvasValue>({
  clusterId: '',
  tabStop: null,
  selectedId: null,
  register: () => {},
  focus: () => {},
});
