import styles from './CommandPalette.module.css';

/**
 * The palette's own surfaces, so every colour in it is a token measured in both schemes: the content on the palette
 * surface, and a row's selected state on the row-hover surface, with its words in the text and dimmed tokens. Mantine's
 * own selected fill and dimmed words are not, and the dimmed hidden-feature row fell below 4.5:1 on it.
 */
export const PALETTE_CLASSES = {
  content: styles.content,
  actionsGroup: styles.group,
  action: styles.action,
  actionLabel: styles.label,
  actionDescription: styles.description,
  actionSection: styles.section,
} as const;

/** The label of a row whose action destroys something. */
export const PALETTE_ROW = { danger: styles.danger } as const;
