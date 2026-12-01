## 1. Backend

- [x] 1.1 `TopologyGraphSource`, `TopologyGraphService`, the `TopologyGraphView` records and `GET /clusters/{id}/topology/graph`; regenerate `openapi.json` and `schema.d.ts`.
- [x] 1.2 Artemis adapter, words ported from `nodeFacts.ts`.
- [x] 1.3 Kafka adapter replacing `KafkaClusterView`; delete the Cluster controller, DTOs and `GET …/kafka/cluster`.
- [x] 1.4 RabbitMQ adapter: nodes, split, alarms, outside endpoints with credentials removed, link cap.
- [x] 1.5 Publish the `topology` stream topic from the Kafka and RabbitMQ scrapes on a changed signature.
- [x] 1.6 `describe_topology` replaces `kafka_describe_cluster`.

## 2. Web

- [x] 2.1 Model: `graphFacts.ts`, neutral `layout.ts`, `topologySearch.ts`, `topologyColumns.tsx`.
- [x] 2.2 Screen: canvas, health strip, panel, table, attention, keyboard model, live updates.
- [x] 2.3 Navigation and landing for the three systems; remove the Kafka Cluster page and the RabbitMQ Nodes page.
- [x] 2.4 Browser flows per system and every state; screenshot sweep in light and dark; findings fixed and recaptured.

## 3. Release

- [x] 3.1 Raise `openbroker.version` to 0.14.0 once it resolves from Maven Central.
- [x] 3.2 Reviewer, one fix round, CI green, empty Sonar list, merge, archive.
