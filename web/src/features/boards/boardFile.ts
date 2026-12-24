import type { BoardRequest, Panel } from './api.ts';
import type { ReadyBoard } from './ready.ts';

const FORMAT = 'board/1';

export const fileOf = ({ name, range, panels }: ReadyBoard): string =>
  `${JSON.stringify({ format: FORMAT, name, range, panels }, null, 2)}\n`;

/** The board a file holds, or undefined when it is not one. What its panels ask for is the server's to check. */
export function boardIn(text: string): BoardRequest | undefined {
  try {
    const { format, name, range, panels } = JSON.parse(text) as Record<string, unknown>;
    if (format !== FORMAT || typeof name !== 'string' || typeof range !== 'string' || !Array.isArray(panels)) {
      return undefined;
    }
    return { name, range, panels: panels as Panel[], audience: 'PRIVATE' };
  } catch {
    return undefined;
  }
}

/** A file name of the board's name. */
export const fileName = (name: string, kind: string) =>
  `${
    name
      .toLowerCase()
      .replaceAll(/[^\p{L}\p{N}]+/gu, '-')
      .replaceAll(/^-|-$/g, '') || 'board'
  }.${kind}`;
