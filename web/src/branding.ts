/**
 * Single source of every user-visible product name on the web side.
 * Mirror of `Branding.java`. See `docs/adr/0001-project-name-and-trademark-risk.md`.
 *
 * A rename is: this file, `Branding.java`, the Maven `artifactId`, the image
 * coordinates, and `index.html` <title>. Nothing else.
 */
export const branding = {
  productName: 'Rahdar',
  productShortName: 'Rahdar',
  tagline:
    'Cluster-wide management and observability for Apache Kafka, RabbitMQ, Apache ActiveMQ Classic and Apache ActiveMQ Artemis',
  trademarkNotice:
    'Apache Kafka, Apache ActiveMQ and Apache ActiveMQ Artemis are trademarks of the Apache ' +
    'Software Foundation. RabbitMQ is a trademark of its owner. Rahdar is an ' +
    'independent project and is not produced by, endorsed by, or affiliated with ' +
    'the Apache Software Foundation or the owner of RabbitMQ.',
  projectUrl: 'https://github.com/sudoitir/rahdar',
  /** Where an upgrader reads how to move to a newer release. */
  upgradeGuideUrl: 'https://rahdar.dev/guide/upgrading',
  releasesUrl: 'https://github.com/sudoitir/rahdar/releases',
  /** The release list the site publishes, which the update check reads when GitHub refuses. */
  releaseFeedUrl: 'https://rahdar.dev/releases.json',
} as const;
