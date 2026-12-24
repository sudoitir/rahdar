/** Reads the blog's posts for `schedule.ts`. */
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import type { Post } from './schedule.ts';

/** Every post under `src`, in the three languages, without the blog indexes. */
export function readPosts(src: string): Post[] {
  return ['blog', 'fa/blog', 'zh/blog'].flatMap((dir) =>
    existsSync(join(src, dir))
      ? readdirSync(join(src, dir))
          .filter((name) => name.endsWith('.md') && name !== 'index.md')
          .map((name) => ({ path: `${dir}/${name}`, text: readFileSync(join(src, dir, name), 'utf8') }))
      : [],
  );
}
