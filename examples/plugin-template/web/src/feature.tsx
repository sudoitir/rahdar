import { createRoute } from '@tanstack/react-router';
import { IconNotes } from '@tabler/icons-react';
import { CONTRACT, clusterRoute, definePlugin, pluginPath, pluginView, rootRoute } from '@rahdar/plugin-sdk';

import { ID, notesKey } from './api.ts';
import { NotesEstateView } from './NotesEstateView.tsx';
import { NotesList } from './NotesList.tsx';
import { NotesView } from './NotesView.tsx';

/** A page of the cluster, under the plugin's own path: /clusters/<id>/p/acme-notes. */
const notesRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: pluginPath(ID),
  component: pluginView(ID, NotesView),
});

/** A page of the estate, outside any cluster, under the plugin's own path: /p/acme-notes. */
const estateRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: pluginPath(ID),
  component: pluginView(ID, NotesEstateView),
});

/**
 * Everything the plugin adds to Rahdar's UI. Rahdar accepts it only when it stays in its own
 * namespace: routes under p/acme-notes, slot entries named acme-notes.…, the stream topics its
 * plugin.json declares.
 */
export default definePlugin({
  contract: CONTRACT,
  id: ID,
  routes: { root: [estateRoute], cluster: [notesRoute] },
  nav: [
    {
      group: 'messaging',
      order: 90,
      label: 'Notes',
      icon: IconNotes,
      path: pluginPath(ID),
      permission: `${ID}:read`,
    },
  ],
  // In the estate sidebar, under Plugins; 'messaging' is allowed too, and any other heading is moved to Plugins.
  // Its gate must be a global permission: an estate page is about the whole installation, so Rahdar refuses an
  // entry gated by a cluster's.
  estateNav: [
    {
      group: 'plugins',
      order: 10,
      label: 'Notes',
      icon: IconNotes,
      path: pluginPath(ID),
      access: [{ permission: `${ID}:overview` }],
    },
  ],
  slots: {
    // In every subscription's detail drawer.
    'subscription.detail.panels': [
      {
        id: `${ID}.subscription-notes`,
        order: 90,
        title: 'Notes',
        Component: ({ clusterId, subscription }) => (
          <NotesList clusterId={clusterId} subscription={subscription.name} />
        ),
      },
    ],
  },
  streamTopics: {
    // The backend publishes this topic on every change; open views refresh.
    [ID]: ({ clusterId, invalidate }) => invalidate(notesKey(clusterId)),
  },
  // The same topic on the estate page, from every cluster the viewer may see. An estate query key starts with the
  // plugin's id, which is also what Rahdar invalidates after a gap, since nothing is replayed.
  estateStreamTopics: {
    [ID]: ({ invalidate }) => invalidate([ID, 'estate']),
  },
});
