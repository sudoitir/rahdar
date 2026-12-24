/**
 * Lets only so many reads run at once, the rest waiting here for their turn. The server refuses a user's heavy reads past
 * a few, where a page of charts asks for many.
 */
export function turns(atOnce: number): <T>(read: () => Promise<T>) => Promise<T> {
  let running = 0;
  const waiting: (() => void)[] = [];
  return async (read) => {
    if (running >= atOnce) await new Promise<void>((resolve) => waiting.push(resolve));
    else running++;
    try {
      return await read();
    } finally {
      // The turn goes to the next one, so nobody else takes it in between.
      const next = waiting.shift();
      if (next) next();
      else running--;
    }
  };
}
