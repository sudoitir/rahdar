## MODIFIED Requirements

### Requirement: A plugin's assistant tools declare the permission Rahdar enforces

Each assistant tool a plugin declares SHALL name its access, either as a `permission` of its own with a `scope` (`resource`, `cluster` or `global`) or as a list of `clusters`, and a `posture` of `read` or `write`. Rahdar SHALL check the caller's permission before the tool runs: on the cluster in `clusterId` for a `cluster` tool, on the resource its argument names for a `resource` tool (each denial hidden as Rahdar's own tools hide it), and globally for a `global` tool, naming the permission. The plugin's code SHALL NOT run when the check fails.

#### Scenario: A tool without a permission is refused
- **WHEN** a plugin declares an assistant tool with no `permission`, or one it does not declare
- **THEN** the install is refused, naming the tool

#### Scenario: A denied cluster tool hides the cluster
- **WHEN** a key without a grant on a cluster calls a plugin's cluster tool for it
- **THEN** the answer is "No such cluster, or this key has no grant on it", and the plugin's method was not invoked

#### Scenario: A denied resource tool hides the resource
- **WHEN** an Orders-only key calls a plugin's resource tool for subscription `billing.in`
- **THEN** the answer is the same as for a subscription that does not exist, and the plugin's method was not invoked

#### Scenario: A denied global tool names the permission
- **WHEN** a key without `acme-notes:admin` calls a global tool that declares it
- **THEN** the answer names `acme-notes:admin`, and the plugin's method was not invoked

#### Scenario: An allowed call reaches the plugin
- **WHEN** the key's owner holds the declared permission on the cluster
- **THEN** the tool runs with the plugin's class loader

#### Scenario: A read tool that is not read-only is refused
- **WHEN** a tool declared `read` is annotated `readOnlyHint = false`
- **THEN** activation is refused, naming the tool

### Requirement: Discovery shows each plugin tool's access and parameters

`rahdar_help` (its index and each topic) and `rahdar://tools` SHALL show every plugin tool's permission and scope, or for a tool that names several clusters each entry's argument, permission and resource, and each declared parameter's values, shape and note.

#### Scenario: Help shows the permission
- **WHEN** `rahdar_help` is called with a plugin tool's name
- **THEN** it returns the tool's permission, scope and declared parameters

#### Scenario: Help shows each cluster entry
- **WHEN** `rahdar_help` is called with a plugin tool that declares `clusters`
- **THEN** it returns each entry's argument and permission

### Requirement: Plugins contribute to the estate and to a cluster separately

A plugin MAY contribute estate navigation entries, listed under the estate's Plugins heading whatever heading they name, leading into the plugin's own namespace and taking no keyboard letter. A plugin MAY contribute settings sections to the estate's Settings, which receive no cluster and SHALL NOT be scoped to a broker system, or to a cluster's Settings, which receive the cluster; both are listed under Plugins. A bundle breaking these rules SHALL be refused with the reason.

#### Scenario: A plugin's estate entry

- **WHEN** an active plugin contributes an estate navigation entry naming the Overview heading
- **THEN** the entry is listed under Plugins in the estate sidebar

#### Scenario: An entry outside the plugin's namespace

- **WHEN** a plugin bundle contributes an estate navigation entry whose path is outside its namespace
- **THEN** the bundle's UI is refused with a reason naming the entry, and the rest of the console works

#### Scenario: A system-scoped estate settings section

- **WHEN** a plugin bundle contributes an estate settings section scoped to the Artemis system
- **THEN** the bundle's UI is refused with the reason

#### Scenario: A cluster settings section

- **WHEN** an active plugin contributes a cluster settings section
- **THEN** it is listed under Plugins on every cluster's Settings and receives that cluster's id

### Requirement: Work that runs as its owner is checked on every run

A plugin's work that runs later as its owner SHALL declare to Rahdar the permissions and resources
it needs when it is published or enabled. Rahdar SHALL refuse the publish when the owner lacks any
of them, naming each, SHALL check them again before each run, and SHALL suspend the work with the
reason when the owner has lost one, resuming it only when the owner holds them again and someone
re-enables it.

#### Scenario: Publishing without send rights on a target

- **WHEN** a user publishes work that sends to `billing.in` without `message:send` on it
- **THEN** the publish is refused, naming `message:send` and `billing.in`

#### Scenario: Losing a right suspends the work

- **WHEN** the owner is removed from the team owning the work's source subscription
- **THEN** the work is suspended before its next run, and shows why

#### Scenario: Losing one of two clusters suspends the work

- **WHEN** work needs `message:send` on cluster A and `message:consume` on cluster B, and the owner's grant on B is removed
- **THEN** the work is suspended before its next run with a reason naming B, and enabling it is refused until the owner holds the grant again

## ADDED Requirements

### Requirement: Plugins list the clusters a caller holds a permission on

Rahdar SHALL offer plugins, on the `@PluginApi` bean that gives the Rahdar version, the clusters on which the current caller holds a given permission, by id with their display names, ordered by name. For a permission with scope `resource` it SHALL count grants only, never a team's patterns or shares, so every cluster listed may be acted on as a whole. A permission the installation does not know SHALL list no cluster.

#### Scenario: Two of three clusters are listed

- **WHEN** a caller holds `acme-notes:count` on clusters Beta and Alpha but not Gamma, and a plugin asks for the clusters holding it
- **THEN** it receives Alpha and Beta, in that order, with their ids

#### Scenario: A team's queue does not list the cluster

- **WHEN** a caller's team owns queues on cluster A and the caller holds no grant of `message:send` there
- **THEN** cluster A is not listed for `message:send`

#### Scenario: An unknown permission lists nothing

- **WHEN** a plugin asks for the clusters holding a permission no module declares
- **THEN** it receives none

### Requirement: A plugin tool may name several clusters

A plugin assistant tool MAY declare `clusters`, one to four entries of `{arg, permission, resourceArg?, resourceType?}`, instead of a top-level `scope` and `permission`. Rahdar SHALL require each entry's permission on every cluster its argument names, and on its queue or address for a `resource` entry, before the tool runs. A denial on one of several clusters SHALL NOT say which cluster it was.

#### Scenario: A tool naming two held clusters runs
- **WHEN** a key whose owner holds `acme-notes:count` on clusters A and B calls a tool whose `clusters` entry names both
- **THEN** the tool runs

#### Scenario: A two-cluster call with one denied cluster is refused
- **WHEN** the key's owner holds `acme-notes:count` on cluster A only, and calls that tool naming A and B
- **THEN** the answer says a named cluster does not exist or has no grant, names neither cluster, the plugin's method was not invoked, and a refusal naming B is recorded

#### Scenario: An unregistered cluster is answered as a denied one
- **WHEN** the call names cluster A and an id no cluster has
- **THEN** the answer is the same as for a cluster the key has no grant on

#### Scenario: Each entry is checked with its own permission
- **WHEN** a tool requires `acme-notes:read` on its `sourceClusterId` and `acme-notes:write` on its `targetClusterId`, and the owner holds `acme-notes:read` on both clusters but `acme-notes:write` on neither
- **THEN** the call is refused before the plugin runs

### Requirement: A tool that names several clusters is declared consistently

The install SHALL be refused, naming the tool, when it declares both `clusters` and a top-level `permission` or neither, or a `clusters` entry repeats its argument, names a permission not its own or of scope `global`, or is a `resource` entry without its resource argument and type. An entry's argument SHALL hold a cluster id or a non-empty array of them, and a call SHALL name at most 16 distinct clusters; otherwise the call is malformed.

#### Scenario: A malformed or oversized cluster list is a malformed call
- **WHEN** a `clusters` argument is an empty array, holds a value that is not a cluster id, or names 17 distinct clusters
- **THEN** the call is answered as malformed (-32602) and the plugin's method was not invoked

#### Scenario: A clusters entry with a global permission is refused at install
- **WHEN** a plugin declares a tool whose `clusters` entry names a permission with scope `global`
- **THEN** the install is refused, naming the tool

#### Scenario: A clusters argument missing from the schema is refused at activation
- **WHEN** a tool's `clusters` entry names `clusterIds` and its schema does not require it as a string or an array of strings
- **THEN** activation is refused, naming the tool

### Requirement: A plugin's estate entry is gated by a global permission

An estate navigation entry a plugin contributes SHALL name in its `access` only permissions the installation knows with scope `global`, the plugin's own or Rahdar's. The manifest SHALL give each permission's scope so the console can check it. A bundle breaking this SHALL be refused with a reason naming the entry.

#### Scenario: An estate entry gated by a cluster permission

- **WHEN** a plugin bundle contributes an estate navigation entry whose `access` names a permission with scope `cluster`, or one the installation does not know
- **THEN** the bundle's UI is refused with a reason naming the entry, and the rest of the console works

### Requirement: A plugin tool's schema matches its declaration

Activation SHALL be refused, naming the tool, when the registered and declared tools differ; when a `cluster` or `resource` tool takes no required string `clusterId`, or a `resource` tool no required string for its resource; when a `clusters` entry's argument is not a required string or array of strings; when a tool's `readOnlyHint` is not true exactly when its posture is `read`; or when a tool's scope does not match its permission's scope.

#### Scenario: A clusters argument of the wrong type

- **WHEN** a tool's `clusters` entry names `clusterIds` and its schema declares it as a number
- **THEN** activation is refused, naming the tool
