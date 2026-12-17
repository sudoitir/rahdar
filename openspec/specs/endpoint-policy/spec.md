# endpoint-policy Specification

## Purpose

Decides which broker addresses Rahdar may connect to, so that an address typed at registration or advertised by a broker cannot make Rahdar reach cloud metadata or another address the installation forbids, and states where the check runs.

## Requirements

### Requirement: Rahdar connects only to addresses the endpoint policy allows

The system SHALL check every broker address before it connects to it, and SHALL refuse an address whose host resolves to a link-local or unspecified address unless an allowed range covers it, or to an address in a denied range, or whose host matches a denied pattern, and SHALL refuse an address it cannot read and a host that does not resolve.

#### Scenario: A cloud metadata address is refused

- **WHEN** an operator checks a connection whose Jolokia URL is `http://169.254.169.254/`
- **THEN** the check fails with the problem `endpoint-refused`, naming the field and the rule `link-local`, and nothing is contacted

#### Scenario: A private broker is allowed by default

- **WHEN** an operator checks a connection to `tcp://10.0.4.7:61616`
- **THEN** the policy allows it

#### Scenario: A denied host pattern

- **WHEN** the installation denies `*.internal` and an operator registers `tcp://db.internal:61616`
- **THEN** registration is refused with the rule `denied-host`

#### Scenario: A host that cannot be resolved is refused

- **WHEN** an operator checks a connection whose host does not resolve, or whose address cannot be read
- **THEN** the check fails with the problem `endpoint-refused`, naming the field and the rule `unresolvable` or `unparseable`, and nothing is contacted

#### Scenario: An advertised name only the broker's network resolves

- **WHEN** a broker advertises a node address whose host Rahdar cannot resolve
- **THEN** the policy lets it through, because nothing can be dialled at it, and every other rule still applies

#### Scenario: A name that resolves differently later

- **WHEN** a registered host's name later resolves to a link-local address
- **THEN** the next connection to it is refused and the node is reported unreachable with the policy as its cause

#### Scenario: An advertised address is checked

- **WHEN** a broker advertises a node address the policy refuses
- **THEN** the node is not adopted and the refusal is recorded

### Requirement: The endpoint policy is configured installation-wide

The installation settings SHALL hold the denied ranges, the allowed ranges and the denied host patterns. A change SHALL be audited, and only a user who may change installation settings MAY change it.

#### Scenario: An allowed range overrides the default

- **WHEN** an administrator allows `169.254.10.0/24` and an operator registers a broker at `169.254.10.5`
- **THEN** the policy allows it
