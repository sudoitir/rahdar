import classes from './LaneRows.module.css';

/** The most characters of a part that must fit before it is worth drawing: enough to tell it from another. */
const USEFUL = 16;

/**
 * Where a row's subject is, dimmed after its name: "events, on Page.Views". Each part is drawn while a useful piece of it
 * fits; with less room the line leaves it out, and its title and what the row opens still say it.
 */
export function Beside({ words }: Readonly<{ words: string | undefined }>) {
  if (!words) return null;
  return words.split(/(?=, )/).map((part) => (
    <span
      key={part}
      className={classes.dim}
      // A letter is about four fifths of a figure wide, which is what `ch` measures.
      style={{ minInlineSize: `${(Math.min(USEFUL, part.length) * 0.8).toFixed(1)}ch` }}
    >
      {part}
    </span>
  ));
}
