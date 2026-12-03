import { InlineCodeHighlight } from '@mantine/code-highlight';

import classes from './BodyCode.module.css';

/**
 * A body as coloured text. The block scrolls when a line is long (a base64 body is one line), so the block itself takes
 * focus and is named for what it holds: a keyboard cannot reach what only a pointer scrolls. The Body section has its
 * own Copy.
 */
export function BodyCode({ code, language }: Readonly<{ code: string; language: string }>) {
  return (
    <section tabIndex={0} aria-label="Body text, scrollable" className={classes.scroller}>
      <InlineCodeHighlight code={code} language={language} className={classes.code} />
    </section>
  );
}
