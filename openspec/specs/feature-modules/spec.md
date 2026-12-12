# feature-modules Specification

## Purpose
Defines how an installation of Rahdar is composed from modules. It covers what a feature declares, which modules are required, how an operator enables or disables a feature at startup, the manifest that tells clients what this installation offers, and how a disabled feature behaves everywhere it would otherwise appear.

## Requirements

### Requirement: A feature declares what it contributes

Every feature SHALL declare a stable identifier, a human title, the contract version it was built against, the features it requires, and the permissions, operational settings, stream topics, agent-surface tools and cluster features it contributes. A cluster feature SHALL declare its id, label, group, whether it reads or writes, and what the cluster must have for it. The installation's catalogue of permissions, settings, topics, tools and cluster features SHALL be assembled from these declarations and from nowhere else. A plugin's cluster feature ids SHALL be inside its own namespace.

#### Scenario: Declarations assemble the catalogue

- **WHEN** the installation starts with a set of enabled features
- **THEN** the permission catalogue, settings registry, recognised stream topics, agent tool catalogue and cluster feature catalogue each contain exactly the entries those features declare

#### Scenario: Two features cannot claim the same contribution

- **WHEN** two features declare the same permission, setting key, topic, tool name or cluster feature id
- **THEN** the build fails verification before the installation can be packaged

#### Scenario: A disabled feature declares no cluster feature

- **WHEN** an optional feature is disabled at startup
- **THEN** none of its cluster features appears in any ledger

### Requirement: A feature built against another contract version is refused

The system SHALL define one contract version. A feature declaring a different version SHALL cause the build to fail verification, and SHALL never be loaded into a running installation.

#### Scenario: Mismatched contract version fails the build

- **WHEN** a feature declares a contract version other than the installation's
- **THEN** verification fails and names the feature and both versions

### Requirement: Optional features can be disabled at startup

The system SHALL enable each feature unless the startup property `rahdar.features.<id>.enabled` is `false`. The system SHALL identify a set of required modules: the kernel, broker connectivity, cluster registration and scraping. A required module SHALL NOT be disableable. Enablement SHALL be fixed for the life of the process.

#### Scenario: A feature is enabled by default

- **WHEN** no enablement property is set for a feature
- **THEN** the feature is enabled

#### Scenario: Disabling a required module is refused

- **WHEN** the enablement property for a required module is set to `false`
- **THEN** startup fails with a message naming the module and stating that it cannot be disabled

#### Scenario: Disabling a feature another enabled feature requires is refused

- **WHEN** a feature is disabled while an enabled feature declares that it requires it
- **THEN** startup fails with a message naming both features

### Requirement: A disabled feature is absent from every surface

When a feature is disabled, the system SHALL NOT serve its endpoints, SHALL NOT run its background jobs, and SHALL NOT offer its agent tools, stream topics, settings or permissions in their catalogues. The database schema SHALL remain unchanged, so re-enabling the feature needs no migration.

A request to an endpoint belonging to a disabled feature SHALL receive a `404` problem detail whose type identifies the feature as disabled and names the property that enables it.

#### Scenario: A disabled feature's endpoint explains itself

- **WHEN** a client calls an endpoint of a disabled feature
- **THEN** the response is `404` with a problem detail stating that the feature is disabled on this installation and naming `rahdar.features.<id>.enabled`

#### Scenario: A disabled feature runs nothing in the background

- **WHEN** a feature is disabled
- **THEN** none of its scheduled jobs run and none of its broker subscriptions are opened

#### Scenario: Re-enabling needs no migration

- **WHEN** a disabled feature is enabled and the installation restarts
- **THEN** the feature works against the existing database with no schema change

### Requirement: The installation publishes a manifest

The system SHALL expose an authenticated read of the installation's manifest. It SHALL contain:
- the contract version;
- for every built-in feature and every installed plugin: its identifier, its title, its origin (built-in or plugin), whether it is enabled, and the permissions and topics it declares;
- for every plugin, additionally: its version, its vendor, its status, and where its UI entry is served;
- the permission catalogue, with the feature that owns each permission;
- the configured identity providers;
- a version value that changes whenever the set of active plugins changes.

The manifest SHALL describe what the installation offers and SHALL NOT be treated as an authorization decision: every endpoint enforces permissions regardless of what a client derived from the manifest.

#### Scenario: The manifest lists enabled and disabled features

- **WHEN** an authenticated client reads the manifest on an installation with one feature disabled
- **THEN** every built-in feature appears, the disabled one is marked not enabled, and its permissions are absent from the permission catalogue

#### Scenario: The manifest lists installed plugins with their status

- **WHEN** an authenticated client reads the manifest on an installation with one active plugin and one failed plugin
- **THEN** both appear with origin plugin, their versions and statuses, only the active one's permissions appear in the catalogue, and only the active one carries a UI entry

#### Scenario: The manifest version changes with the plugin set

- **WHEN** a plugin is activated or disabled
- **THEN** the manifest's version value differs from the value read before the change

#### Scenario: The manifest requires authentication

- **WHEN** an unauthenticated client requests the manifest
- **THEN** the response is `401` with a problem detail body

#### Scenario: A client cannot gain access through the manifest

- **WHEN** a client calls an enabled feature's endpoint without the permission that endpoint requires
- **THEN** the request is refused exactly as it would be had the client never read the manifest

### Requirement: A feature can be a runtime plugin

A feature SHALL be either built into the installation or installed at runtime as a plugin. A plugin SHALL declare the same kinds of contribution as a built-in feature, and its contributions SHALL join and leave the permission catalogue, settings registry, recognised stream topics and agent tool catalogue as it is activated and deactivated, without a restart. A plugin's identifier SHALL never equal a built-in feature's identifier, and SHALL never be required by a built-in feature.

#### Scenario: An activated plugin's contributions join the catalogues

- **WHEN** a plugin declaring a permission, a setting and a topic is activated
- **THEN** the permission catalogue, settings registry and recognised topics include them without a restart, attributed to the plugin

#### Scenario: A deactivated plugin's contributions leave the catalogues

- **WHEN** that plugin is disabled
- **THEN** its permission, setting and topic are no longer listed, and its endpoints answer `404` with problem type `feature-disabled`
