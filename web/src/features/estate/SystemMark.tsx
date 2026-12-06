import classes from './SystemMark.module.css';

/**
 * A system's one-letter mark (A, K, R) beside a cluster's name, named for a screen reader by the system's name. It is
 * a hairline square and never a colour: the letter is the first of the system's id, and it only helps the eye group
 * rows of one system.
 */
export function SystemMark({ system }: Readonly<{ system: { id: string; name: string } }>) {
  return (
    <span className={classes.mark} role="img" aria-label={system.name} title={system.name}>
      {system.id.charAt(0).toUpperCase()}
    </span>
  );
}
