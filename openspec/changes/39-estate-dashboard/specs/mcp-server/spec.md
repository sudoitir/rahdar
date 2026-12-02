## ADDED Requirements

### Requirement: The assistant reads the estate overview
The MCP server SHALL offer an `estate_overview` read tool that takes no arguments. It SHALL return the attention list, the clusters with their health, reachability, freshness and figures, and the totals with their accuracy, filtered exactly as the REST overview is. Its lists SHALL be capped and ordered as the REST overview's are. It SHALL NOT include sparkline points.

#### Scenario: The assistant asks what needs attention
- **WHEN** an assistant calls `estate_overview` for a user granted one cluster
- **THEN** the result holds that cluster's attention entries and figures, and names no other cluster
