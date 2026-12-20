const MAX_PATTERN = 120;
const ORIGIN = '{origin}';
const GROUP = '{group}';
const LITERAL_CHARACTERS = /^[A-Za-z0-9._-]*$/;

function count(text: string, needle: string): number {
  return text.split(needle).length - 1;
}

/**
 * The server's grammar for a naming rule (DeadLetterConventions.validate), in the server's order and words, so a rule
 * is refused on blur with the message the server would give. Returns the first message, or null when the pattern is
 * allowed. The server stays the judge: it checks again, and a duplicate or the 50-rule cap is only its to know.
 */
export function namingRuleProblem(pattern: string): string | null {
  if (pattern.length > MAX_PATTERN) return 'Keep the pattern to 120 characters.';
  const literals = pattern.replaceAll(ORIGIN, '').replaceAll(GROUP, '');
  if (!LITERAL_CHARACTERS.test(literals)) {
    return 'Use only letters, digits, dots, hyphens, underscores, {origin} and {group}.';
  }
  if (count(pattern, ORIGIN) !== 1) return "Use {origin} once, where the original topic's name goes.";
  if (count(pattern, GROUP) > 1) return 'Use {group} at most once.';
  if (pattern.includes(ORIGIN + GROUP) || pattern.includes(GROUP + ORIGIN)) {
    return 'Put at least one character between {origin} and {group}.';
  }
  if (literals === '') return "Add the characters that make it a dead-letter topic's name, such as .dlq.";
  return null;
}
