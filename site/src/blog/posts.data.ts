import { createContentLoader } from 'vitepress';

export interface Post {
  url: string;
  title: string;
  date: string;
  description: string;
}

declare const data: Post[];
export { data };

// Everything published under src/blog/ except the index and drafts, newest first.
export default createContentLoader('blog/*.md', {
  transform(pages): Post[] {
    return pages
      .filter((p) => !p.url.endsWith('/blog/') && !p.frontmatter.draft)
      .sort((a, b) => +new Date(b.frontmatter.date) - +new Date(a.frontmatter.date))
      .map((p) => ({
        url: p.url,
        title: String(p.frontmatter.title),
        date: new Date(p.frontmatter.date).toISOString().slice(0, 10),
        description: String(p.frontmatter.description ?? ''),
      }));
  },
});
