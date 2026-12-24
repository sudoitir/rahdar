interface Option {
  value: string;
  label: string;
}

/** A `Select`'s options with the value it holds among them: a filter on a value the list does not offer still shows. */
export function withHeld(options: Option[], held: string | undefined): Option[] {
  return !held || options.some((option) => option.value === held)
    ? options
    : [{ value: held, label: held }, ...options];
}
