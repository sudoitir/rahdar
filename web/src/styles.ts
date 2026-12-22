/**
 * The fonts and style sheets of the application; `main.tsx` and the test pages load them. Those of the component library
 * are in a cascade layer, so ours win a tie in whatever order the build loads them: it puts the ones here last.
 */
import './fonts.css';
import '@mantine/core/styles.layer.css';
import '@mantine/notifications/styles.layer.css';
import '@mantine/spotlight/styles.layer.css';
import '@mantine/charts/styles.layer.css';
import '@mantine/code-highlight/styles.layer.css';
import '@mantine/dates/styles.layer.css';
import '@xyflow/react/dist/style.css';
import './theme.css';
